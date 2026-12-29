package com.zohaib.wifiguard.backend.engine;

import com.zohaib.wifiguard.backend.core.Core;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a candidate range into contiguous tasks and tracks their lifecycle
 * (QUEUED -> ASSIGNED/RUNNING -> COMPLETED, with lease-based requeue).
 * All mutable state is guarded by the monitor of this instance.
 */
public class WorkScheduler {

    private final String sessionId;
    private final long totalCandidates;
    private final List<Core.SimTask> tasks;
    private long taskCounter;

    public WorkScheduler(String sessionId, long totalCandidates) {
        if (sessionId == null || sessionId.isEmpty()) {
            throw new IllegalArgumentException("sessionId must be non-empty");
        }
        if (totalCandidates < 0) {
            throw new IllegalArgumentException("totalCandidates must be >= 0");
        }
        this.sessionId = sessionId;
        this.totalCandidates = totalCandidates;
        this.tasks = new ArrayList<Core.SimTask>();
        this.taskCounter = 0L;
    }

    /**
     * Splits [0, totalCandidates) into taskCount contiguous, non-overlapping
     * ranges with unique task ids. Stores them as QUEUED and returns a copy.
     */
    public synchronized List<Core.SimTask> planTasks(int taskCount) {
        if (taskCount <= 0) {
            throw new IllegalArgumentException("taskCount must be > 0");
        }
        if (!tasks.isEmpty()) {
            throw new IllegalStateException("Tasks already planned for session " + sessionId);
        }
        long base = totalCandidates / taskCount;
        long remainder = totalCandidates % taskCount;
        long start = 0L;
        for (int i = 0; i < taskCount; i++) {
            long size = base + (i < remainder ? 1L : 0L);
            long end = start + size;
            if (size > 0L) {
                String taskId = sessionId + "-task-" + taskCounter++;
                Core.SimTask task = new Core.SimTask(taskId, sessionId, start, end);
                task.state = Core.TaskState.QUEUED;
                tasks.add(task);
            }
            start = end;
        }
        return snapshot();
    }

    /**
     * Assigns the first QUEUED task to the given worker with a lease expiry.
     * Returns null when no queued task is available.
     */
    public synchronized Core.SimTask assignNext(String workerId, long leaseMs) {
        if (workerId == null || workerId.isEmpty()) {
            throw new IllegalArgumentException("workerId must be non-empty");
        }
        if (leaseMs <= 0L) {
            throw new IllegalArgumentException("leaseMs must be > 0");
        }
        for (Core.SimTask task : tasks) {
            if (task.state == Core.TaskState.QUEUED) {
                task.state = Core.TaskState.ASSIGNED;
                task.workerId = workerId;
                task.leaseExpiresAtMs = System.currentTimeMillis() + leaseMs;
                task.progress = 0L;
                task.found = false;
                task.foundIndex = -1L;
                return copyOf(task);
            }
        }
        return null;
    }

    /**
     * Completes a task. Only the owning worker may complete it; duplicate or
     * stale completions return false.
     */
    public synchronized boolean complete(String taskId, String workerId,
                                         boolean found, long foundIndex, long checkedCount) {
        if (taskId == null || workerId == null) {
            return false;
        }
        for (Core.SimTask task : tasks) {
            if (!taskId.equals(task.taskId)) {
                continue;
            }
            if (task.state != Core.TaskState.ASSIGNED
                    && task.state != Core.TaskState.RUNNING) {
                return false; // duplicate or already finalized
            }
            if (!workerId.equals(task.workerId)) {
                return false; // not the owning worker
            }
            task.state = Core.TaskState.COMPLETED;
            task.progress = task.size();
            task.found = found;
            task.foundIndex = found ? foundIndex : -1L;
            if (checkedCount >= 0L && checkedCount < task.progress) {
                task.progress = checkedCount;
            }
            return true;
        }
        return false;
    }

    /**
     * Requeues ASSIGNED/RUNNING tasks whose lease has expired. Returns count.
     */
    public synchronized int requeueExpired(long nowMs) {
        int count = 0;
        for (Core.SimTask task : tasks) {
            if ((task.state == Core.TaskState.ASSIGNED
                    || task.state == Core.TaskState.RUNNING)
                    && task.leaseExpiresAtMs > 0L
                    && nowMs >= task.leaseExpiresAtMs) {
                task.state = Core.TaskState.QUEUED;
                task.workerId = null;
                task.leaseExpiresAtMs = 0L;
                count++;
            }
        }
        return count;
    }

    /** Cancels every unfinished task (session found/stopped). Late worker
     *  results for cancelled tasks are rejected by complete(). */
    public synchronized int cancelPending() {
        int count = 0;
        for (Core.SimTask task : tasks) {
            if (task.state == Core.TaskState.QUEUED
                    || task.state == Core.TaskState.ASSIGNED
                    || task.state == Core.TaskState.RUNNING
                    || task.state == Core.TaskState.INTERRUPTED) {
                task.state = Core.TaskState.CANCELLED;
                task.workerId = null;
                task.leaseExpiresAtMs = 0L;
                count++;
            }
        }
        return count;
    }

    /** Requeues unfinished tasks owned by a disconnected/removed worker. */
    public synchronized int requeueWorker(String workerId) {
        if (workerId == null) return 0;
        int count = 0;
        for (Core.SimTask task : tasks) {
            if ((task.state == Core.TaskState.ASSIGNED
                    || task.state == Core.TaskState.RUNNING)
                    && workerId.equals(task.workerId)) {
                task.state = Core.TaskState.QUEUED;
                task.workerId = null;
                task.leaseExpiresAtMs = 0L;
                task.progress = 0L;
                count++;
            }
        }
        return count;
    }

    public synchronized long completedCandidates() {
        long total = 0L;
        for (Core.SimTask task : tasks) {
            total += task.progress;
        }
        return total;
    }

    public synchronized int pendingTasks() {
        int count = 0;
        for (Core.SimTask task : tasks) {
            if (task.state == Core.TaskState.QUEUED
                    || task.state == Core.TaskState.ASSIGNED
                    || task.state == Core.TaskState.RUNNING
                    || task.state == Core.TaskState.INTERRUPTED) {
                count++;
            }
        }
        return count;
    }

    public synchronized int completedTasks() {
        int count = 0;
        for (Core.SimTask task : tasks) {
            if (task.state == Core.TaskState.COMPLETED) {
                count++;
            }
        }
        return count;
    }

    /** Returns a defensive copy of the task list. */
    public synchronized List<Core.SimTask> tasks() {
        return snapshot();
    }

    /**
     * Normalizes capacities into shares summing to 1.0. If every capacity is
     * zero (or the array is empty), returns equal zeros.
     */
    public static double[] capacityShares(double[] capacities) {
        if (capacities == null || capacities.length == 0) {
            return new double[0];
        }
        double sum = 0.0;
        for (double c : capacities) {
            if (c > 0.0) {
                sum += c;
            }
        }
        double[] shares = new double[capacities.length];
        if (sum <= 0.0) {
            return shares; // all zeros
        }
        for (int i = 0; i < capacities.length; i++) {
            shares[i] = capacities[i] > 0.0 ? capacities[i] / sum : 0.0;
        }
        return shares;
    }

    private List<Core.SimTask> snapshot() {
        List<Core.SimTask> copy = new ArrayList<Core.SimTask>(tasks.size());
        for (Core.SimTask task : tasks) {
            copy.add(copyOf(task));
        }
        return copy;
    }

    private static Core.SimTask copyOf(Core.SimTask task) {
        Core.SimTask copy = new Core.SimTask(task.taskId, task.sessionId,
                task.rangeStart, task.rangeEnd);
        copy.workerId = task.workerId;
        copy.progress = task.progress;
        copy.state = task.state;
        copy.leaseExpiresAtMs = task.leaseExpiresAtMs;
        copy.found = task.found;
        copy.foundIndex = task.foundIndex;
        return copy;
    }
}
