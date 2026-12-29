package com.zohaib.wifiguard.backend.bridge;

import android.webkit.JavascriptInterface;
import com.zohaib.wifiguard.backend.core.Core;
import com.zohaib.wifiguard.backend.engine.BenchmarkEngine;
import com.zohaib.wifiguard.backend.engine.SessionManager;
import com.zohaib.wifiguard.backend.engine.WorkScheduler;
import com.zohaib.wifiguard.backend.engine.WorkerRegistry;
import com.zohaib.wifiguard.backend.report.ReportGenerator;
import com.zohaib.wifiguard.backend.simulator.RouterSimulator;
import java.util.UUID;

/**
 * WebView bridge: frontend calls window.WiFiGuardBackend.* .
 * Simulator/ESP-lab only; no real-router password guessing anywhere.
 */
public class BackendBridge {
    private final WorkerRegistry registry = new WorkerRegistry();
    private SessionManager session;
    private WorkScheduler scheduler;

    @JavascriptInterface public synchronized String getStatusJson() {
        Core.SessionInfo s = session == null ? new Core.SessionInfo("none") : session.info();
        return ReportGenerator.toJson(s, registry.all());
    }

    /** Local simulator demo: synthetic credential, lockout auto-wait, measured rate. */
    @JavascriptInterface public synchronized String runLocalSimulator(int digits, String syntheticCredential) {
        if (digits < 1 || digits > 8) return "{\"error\":\"digits 1..8\"}";
        long total = 1; for (int i = 0; i < digits; i++) total *= 10;
        String sid = UUID.randomUUID().toString().substring(0, 8);
        session = new SessionManager(sid);
        session.start(Core.TargetMode.SIMULATOR, total);
        scheduler = new WorkScheduler(sid, total);
        scheduler.planTasks(10);
        RouterSimulator sim = new RouterSimulator(syntheticCredential, 5, 2000);
        RouterSimulator.LockoutDetector detector = new RouterSimulator.LockoutDetector(500, 5000);
        long checked = 0; boolean found = false; long foundIndex = -1;
        long t0 = System.nanoTime();
        outer:
        while (true) {
            Core.SimTask task = scheduler.assignNext("local", 60000);
            if (task == null) break;
            long n = 0;
            for (long i = task.rangeStart; i < task.rangeEnd; i++) {
                while (true) {
                    RouterSimulator.Result r = sim.check(RouterSimulator.candidateForIndex(i, digits));
                    if (r == RouterSimulator.Result.LOCKED_OUT) {
                        detector.onLockedOut();
                        try { Thread.sleep(Math.min(sim.lockoutRemainingMs() + 10, 6000)); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); break outer; }
                        continue; // auto-wait for lockout removal, then continue
                    }
                    n++; checked++;
                    if (r == RouterSimulator.Result.MATCH) { found = true; foundIndex = i; }
                    break;
                }
                if (found) break;
            }
            scheduler.complete(task.taskId, "local", found, foundIndex, n);
            session.addCompleted(n, found);
            if (found) break;
        }
        session.stopAll();
        double secs = (System.nanoTime() - t0) / 1e9;
        return "{\"sessionId\":\"" + sid + "\",\"mode\":\"SIMULATOR\",\"found\":" + found
            + ",\"foundIndex\":" + foundIndex + ",\"checked\":" + checked
            + ",\"lockouts\":" + detector.lockoutCount()
            + ",\"testsPerSec\":" + (secs > 0 ? checked / secs : 0) + "}";
    }

    @JavascriptInterface public String runBenchmark() {
        BenchmarkEngine.Result r = BenchmarkEngine.run(1000);
        return "{\"opsPerSec\":" + r.opsPerSec + ",\"durationMs\":" + r.durationMs + "}";
    }
    @JavascriptInterface public synchronized boolean pauseSession() { return session != null && session.pause(); }
    @JavascriptInterface public synchronized boolean continueSession() { return session != null && session.continueSession(); }
    @JavascriptInterface public synchronized boolean stopAll() { return session != null && session.stopAll(); }
    @JavascriptInterface public String espLabAllowed(String ssid, boolean ownerConfirmedLab) {
        return String.valueOf(RouterSimulator.isEspLabAllowed(ssid, ownerConfirmedLab));
    }
}
