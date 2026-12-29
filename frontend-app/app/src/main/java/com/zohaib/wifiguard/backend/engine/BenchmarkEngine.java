package com.zohaib.wifiguard.backend.engine;
import com.zohaib.wifiguard.backend.core.Core;
public class BenchmarkEngine {
    public static class Result { public double opsPerSec; public long durationMs; public long operations; }
    public static Result run(long durationMs) {
        Result r = new Result(); long start = System.nanoTime(); long ops = 0; long x = 0x9e3779b97f4a7c15L;
        long limit = durationMs * 1000000L;
        while (System.nanoTime() - start < limit) {
            for (int i = 0; i < 1000; i++) { x ^= x << 13; x ^= x >>> 7; x ^= x << 17; x += ops + i; }
            ops += 1000;
        }
        if (x == 42) System.out.println(x);
        r.operations = ops; r.durationMs = durationMs;
        r.opsPerSec = durationMs > 0 ? ops / (durationMs / 1000.0) : 0;
        return r;
    }
    public static double efficiencyScore(Core.WorkerInfo w) {
        if (w == null || w.lastRatePerSec <= 0) return 0;
        return (w.benchmarkOpsPerSec / w.lastRatePerSec) * 100;
    }
}
