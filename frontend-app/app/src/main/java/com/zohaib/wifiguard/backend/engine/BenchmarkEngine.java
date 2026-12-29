package com.zohaib.wifiguard.backend.engine;

import com.zohaib.wifiguard.backend.core.Core;

public class BenchmarkEngine {
    public static class Result {
        public double opsPerSec;
        public long durationMs;
        public long operations;
    }

    public static Result run(long durationMs) {
        Result result = new Result();
        long start = System.nanoTime();
        long operations = 0;
        while (System.nanoTime() - start < durationMs * 1000000) {
            operations++;
        }
        result.opsPerSec = operations / (durationMs * 1.0 / 1000);
        result.durationMs = durationMs;
        result.operations = operations;
        return result;
    }

    public static double efficiencyScore(Core.WorkerInfo w) {
        return (w.benchmarkOpsPerSec / (w.lastRatePerSec * 1.0)) * 100;
    }
}
