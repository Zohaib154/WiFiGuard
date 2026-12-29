package com.zohaib.wifiguard.backend.engine;

import com.zohaib.wifiguard.backend.core.Core;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Thread-safe registry of connected workers.
 * Pure Java, no external dependencies.
 */
public class WorkerRegistry {

    private final Map<String, Core.WorkerInfo> workers = new HashMap<String, Core.WorkerInfo>();

    public synchronized void add(Core.WorkerInfo w) {
        if (w == null || w.workerId == null) {
            return;
        }
        workers.put(w.workerId, w);
    }

    public synchronized Core.WorkerInfo get(String workerId) {
        if (workerId == null) {
            return null;
        }
        return workers.get(workerId);
    }

    public synchronized boolean remove(String workerId) {
        if (workerId == null) {
            return false;
        }
        return workers.remove(workerId) != null;
    }

    public synchronized void touch(String workerId) {
        Core.WorkerInfo w = get(workerId);
        if (w != null) {
            w.lastSeenAtMs = System.currentTimeMillis();
        }
    }

    public synchronized void setState(String workerId, Core.WorkerState s) {
        Core.WorkerInfo w = get(workerId);
        if (w != null && s != null) {
            w.state = s;
        }
    }

    public synchronized List<Core.WorkerInfo> all() {
        List<Core.WorkerInfo> snapshot = new ArrayList<Core.WorkerInfo>(workers.size());
        for (Core.WorkerInfo w : workers.values()) {
            snapshot.add(copyOf(w));
        }
        return Collections.unmodifiableList(snapshot);
    }

    public synchronized List<String> staleIds(long nowMs, long timeoutMs) {
        List<String> stale = new ArrayList<String>();
        for (Core.WorkerInfo w : workers.values()) {
            if (nowMs - w.lastSeenAtMs > timeoutMs) {
                stale.add(w.workerId);
            }
        }
        return stale;
    }

    public synchronized int activeCount() {
        int count = 0;
        for (Core.WorkerInfo w : workers.values()) {
            if (w.state == Core.WorkerState.CONNECTED
                    || w.state == Core.WorkerState.BENCHMARKING
                    || w.state == Core.WorkerState.IDLE
                    || w.state == Core.WorkerState.WORKING) {
                count++;
            }
        }
        return count;
    }

    public synchronized double combinedRatePerSec() {
        double total = 0.0;
        for (Core.WorkerInfo w : workers.values()) {
            if (w.state == Core.WorkerState.WORKING && w.lastRatePerSec > 0) {
                total += w.lastRatePerSec;
            }
        }
        return total;
    }

    private static Core.WorkerInfo copyOf(Core.WorkerInfo src) {
        Core.WorkerInfo copy = new Core.WorkerInfo(src.workerId, src.displayName, src.deviceModel);
        copy.state = src.state;
        copy.benchmarkOpsPerSec = src.benchmarkOpsPerSec;
        copy.lastRatePerSec = src.lastRatePerSec;
        copy.efficiencyScore = src.efficiencyScore;
        copy.batteryPercent = src.batteryPercent;
        copy.charging = src.charging;
        copy.thermalStatus = src.thermalStatus;
        copy.bleLatencyMs = src.bleLatencyMs;
        copy.lastSeenAtMs = src.lastSeenAtMs;
        copy.completedCandidates = src.completedCandidates;
        copy.currentTaskChecked = src.currentTaskChecked;
        return copy;
    }
}
