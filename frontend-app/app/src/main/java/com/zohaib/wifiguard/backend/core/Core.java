package com.zohaib.wifiguard.backend.core;

/** Shared contract for all WiFiGuard backend modules. Pure Java, no deps. */
public final class Core {
    private Core() {}

    public enum SessionState { IDLE, STARTING, RUNNING, PAUSED, STOPPING, COMPLETED, FAILED }
    public enum TaskState { QUEUED, ASSIGNED, RUNNING, COMPLETED, INTERRUPTED, CANCELLED }
    public enum WorkerState { CONNECTED, BENCHMARKING, IDLE, WORKING, INTERRUPTED, DISCONNECTED }
    public enum MessageType {
        HELLO, WELCOME, CAPABILITIES, BENCHMARK_START, BENCHMARK_RESULT,
        ASSIGN_TASK, TASK_PROGRESS, TASK_RESULT, TASK_ACK, HEARTBEAT,
        STOP_ALL, SESSION_STATE, RESUME, PAUSE, CONTINUE
    }
    /** SIMULATOR = built-in synthetic check. ESP_LAB = owner's own ESP lab AP only. */
    public enum TargetMode { SIMULATOR, ESP_LAB }

    public static final class WorkerInfo {
        public String workerId, displayName, deviceModel;
        public WorkerState state = WorkerState.CONNECTED;
        public double benchmarkOpsPerSec, lastRatePerSec, efficiencyScore;
        public int batteryPercent = -1;
        public boolean charging;
        public String thermalStatus = "unknown";
        public long bleLatencyMs = -1, lastSeenAtMs;
        public long completedCandidates;
        public long currentTaskChecked; // in-progress, not yet in completedCandidates
        public WorkerInfo(String workerId, String displayName, String deviceModel) {
            this.workerId = workerId; this.displayName = displayName; this.deviceModel = deviceModel;
            this.lastSeenAtMs = System.currentTimeMillis();
        }
    }

    /** A contiguous slice of the simulator candidate space, e.g. numeric range. */
    public static final class SimTask {
        public String taskId, sessionId, workerId;
        public long rangeStart, rangeEnd; // inclusive start, exclusive end
        public long progress;             // candidates checked in this task
        public TaskState state = TaskState.QUEUED;
        public long leaseExpiresAtMs;
        public boolean found;
        public long foundIndex = -1;
        public SimTask(String taskId, String sessionId, long rangeStart, long rangeEnd) {
            this.taskId = taskId; this.sessionId = sessionId;
            this.rangeStart = rangeStart; this.rangeEnd = rangeEnd;
        }
        public long size() { return Math.max(0, rangeEnd - rangeStart); }
    }

    public static final class SessionInfo {
        public String sessionId;
        public SessionState state = SessionState.IDLE;
        public TargetMode mode = TargetMode.SIMULATOR;
        public long createdAtMs = System.currentTimeMillis(), startedAtMs, endedAtMs;
        public long totalCandidates, completedCandidates;
        public boolean found;
        public SessionInfo(String sessionId) { this.sessionId = sessionId; }
    }

    public static final class Message {
        public String messageId, sessionId, workerId, payload;
        public MessageType type;
        public long sequence, timestampMs;
        public Message(String messageId, String sessionId, String workerId,
                       MessageType type, long sequence, String payload) {
            this.messageId = messageId; this.sessionId = sessionId; this.workerId = workerId;
            this.type = type; this.sequence = sequence; this.payload = payload == null ? "" : payload;
            this.timestampMs = System.currentTimeMillis();
        }
    }
}
