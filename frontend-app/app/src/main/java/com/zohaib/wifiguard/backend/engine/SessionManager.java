package com.zohaib.wifiguard.backend.engine;

import com.zohaib.wifiguard.backend.core.Core;

/**
 * Thread-safe manager for a single assessment session's lifecycle and counters.
 * Credential checks run only against the built-in local simulator or the
 * owner's own ESP lab AP (SSID prefix WiFiGuard-Lab-) with explicit confirmation.
 */
public class SessionManager {

    private final Core.SessionInfo info;

    public SessionManager(String sessionId) {
        this.info = new Core.SessionInfo(sessionId);
    }

    public synchronized Core.SessionInfo info() {
        return info;
    }

    public synchronized boolean start(Core.TargetMode mode, long totalCandidates) {
        if (info.state != Core.SessionState.IDLE && info.state != Core.SessionState.COMPLETED) {
            return false;
        }
        if (mode == null || totalCandidates <= 0) {
            return false;
        }
        info.mode = mode;
        info.totalCandidates = totalCandidates;
        info.completedCandidates = 0;
        info.found = false;
        info.startedAtMs = System.currentTimeMillis();
        info.endedAtMs = 0L;
        info.state = Core.SessionState.RUNNING;
        return true;
    }

    public synchronized boolean pause() {
        if (info.state != Core.SessionState.RUNNING) {
            return false;
        }
        info.state = Core.SessionState.PAUSED;
        return true;
    }

    public synchronized boolean continueSession() {
        if (info.state != Core.SessionState.PAUSED) {
            return false;
        }
        info.state = Core.SessionState.RUNNING;
        return true;
    }

    public synchronized boolean stopAll() {
        if (info.state != Core.SessionState.RUNNING && info.state != Core.SessionState.PAUSED) {
            return false;
        }
        info.state = Core.SessionState.STOPPING;
        info.state = Core.SessionState.COMPLETED;
        info.endedAtMs = System.currentTimeMillis();
        return true;
    }

    public synchronized boolean isRunning() {
        return info.state == Core.SessionState.RUNNING;
    }

    public synchronized void addCompleted(long n, boolean found) {
        if (n <= 0) {
            return;
        }
        info.completedCandidates += n;
        if (found && !info.found) {
            info.found = true;
        }
    }

    public synchronized long elapsedMs(long nowMs) {
        if (info.startedAtMs <= 0L) {
            return 0L;
        }
        long end = info.endedAtMs > 0L ? info.endedAtMs : nowMs;
        long elapsed = end - info.startedAtMs;
        return elapsed > 0L ? elapsed : 0L;
    }
}
