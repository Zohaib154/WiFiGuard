package com.zohaib.wifiguard.backend.simulator;

/**
 * Local credential simulator for WiFiGuard security assessments.
 * Runs ONLY against synthetic credentials; never touches real networks.
 */
public class RouterSimulator {

    public enum Result { MATCH, NO_MATCH, LOCKED_OUT }

    private final String syntheticCredential;
    private final int lockoutAfterFailures;
    private final long lockoutMs;

    private int failures;
    private long lockedUntilMs;

    public RouterSimulator(String syntheticCredential, int lockoutAfterFailures, long lockoutMs) {
        if (syntheticCredential == null) {
            throw new IllegalArgumentException("syntheticCredential must not be null");
        }
        if (lockoutAfterFailures < 0) {
            throw new IllegalArgumentException("lockoutAfterFailures must be >= 0");
        }
        if (lockoutMs < 0) {
            throw new IllegalArgumentException("lockoutMs must be >= 0");
        }
        this.syntheticCredential = syntheticCredential;
        this.lockoutAfterFailures = lockoutAfterFailures;
        this.lockoutMs = lockoutMs;
    }

    /** Constant-time-ish comparison; thread-safe. */
    public synchronized Result check(String candidate) {
        long now = System.currentTimeMillis();
        if (lockoutAfterFailures > 0 && failures >= lockoutAfterFailures) {
            if (lockedUntilMs == 0L) {
                lockedUntilMs = now + lockoutMs;
            }
            if (now < lockedUntilMs) {
                return Result.LOCKED_OUT;
            }
            // Lock expired: reset window.
            failures = 0;
            lockedUntilMs = 0L;
        }
        boolean match = constantTimeEquals(candidate, syntheticCredential);
        if (match) {
            failures = 0;
            lockedUntilMs = 0L;
            return Result.MATCH;
        }
        failures++;
        if (lockoutAfterFailures > 0 && failures >= lockoutAfterFailures) {
            lockedUntilMs = now + lockoutMs;
            return Result.LOCKED_OUT;
        }
        return Result.NO_MATCH;
    }

    private static boolean constantTimeEquals(String a, String b) {
        if (a == null) {
            a = "";
        }
        byte[] x = a.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] y = b.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int max = Math.max(x.length, y.length);
        int diff = (x.length == y.length) ? 0 : 1;
        for (int i = 0; i < max; i++) {
            int xb = i < x.length ? (x[i] & 0xFF) : 0;
            int yb = i < y.length ? (y[i] & 0xFF) : 0;
            diff |= xb ^ yb;
        }
        return diff == 0;
    }

    public synchronized long lockoutRemainingMs() {
        long now = System.currentTimeMillis();
        return lockedUntilMs > now ? lockedUntilMs - now : 0L;
    }

    public synchronized boolean isLockedOut() {
        return lockoutRemainingMs() > 0L;
    }

    public synchronized int failureCount() {
        return failures;
    }

    /** Zero-padded numeric candidate for the given index with the given digit count. */
    public static String candidateForIndex(long index, int digits) {
        if (digits <= 0) {
            throw new IllegalArgumentException("digits must be > 0");
        }
        if (index < 0 || index >= pow10(digits)) {
            throw new IllegalArgumentException("index out of range for digit count");
        }
        char[] out = new char[digits];
        for (int i = digits - 1; i >= 0; i--) {
            out[i] = (char) ('0' + (int) (index % 10L));
            index /= 10L;
        }
        return new String(out);
    }

    private static long pow10(int digits) {
        long v = 1L;
        for (int i = 0; i < digits; i++) {
            v *= 10L;
        }
        return v;
    }

    /**
     * ESP lab selection: the ESP may broadcast a random SSID, so no name
     * prefix is required. The user must pick the network from the real scan
     * list and explicitly confirm it is their own ESP lab. This only labels
     * the lab network for the simulator demo; the app never guesses
     * passwords against a real network.
     */
    public static boolean isEspLabAllowed(String ssid, boolean ownerConfirmedLab) {
        return ownerConfirmedLab && ssid != null && !ssid.trim().isEmpty();
    }

    /** Tracks lockouts and applies exponential backoff waits. */
    public static class LockoutDetector {

        private final long baseWaitMs;
        private final long maxWaitMs;

        private long currentWaitMs;
        private long waitUntilMs;
        private int lockouts;

        public LockoutDetector(long baseWaitMs, long maxWaitMs) {
            if (baseWaitMs <= 0L || maxWaitMs < baseWaitMs) {
                throw new IllegalArgumentException("require 0 < baseWaitMs <= maxWaitMs");
            }
            this.baseWaitMs = baseWaitMs;
            this.maxWaitMs = maxWaitMs;
            this.currentWaitMs = baseWaitMs;
        }

        public synchronized void onLockedOut() {
            lockouts++;
            currentWaitMs = Math.min(maxWaitMs, currentWaitMs == 0L ? baseWaitMs : currentWaitMs * 2L);
            waitUntilMs = System.currentTimeMillis() + currentWaitMs;
        }

        public synchronized void onSuccess() {
            currentWaitMs = baseWaitMs;
            waitUntilMs = 0L;
        }

        public synchronized long currentWaitMs() {
            return currentWaitMs;
        }

        public synchronized boolean shouldWait(long nowMs) {
            return nowMs < waitUntilMs;
        }

        public synchronized long waitRemainingMs(long nowMs) {
            return nowMs < waitUntilMs ? waitUntilMs - nowMs : 0L;
        }

        public synchronized int lockoutCount() {
            return lockouts;
        }
    }
}
