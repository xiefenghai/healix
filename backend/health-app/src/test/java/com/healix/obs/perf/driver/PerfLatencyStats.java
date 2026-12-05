package com.healix.obs.perf.driver;

import java.util.Arrays;

/** 线程安全延迟样本（纳秒），计算 P50/P95/P99。 */
public final class PerfLatencyStats {

    private static final int MAX_SAMPLES = 50_000;

    private final long[] samples = new long[MAX_SAMPLES];
    private int size;
    private long dropped;

    public synchronized void record(long nanos) {
        if (nanos < 0) {
            return;
        }
        if (size < samples.length) {
            samples[size++] = nanos;
        } else {
            dropped++;
            samples[(int) (dropped % samples.length)] = nanos;
        }
    }

    public synchronized Snapshot snapshot() {
        if (size == 0) {
            return new Snapshot(0, 0, 0, 0, 0, dropped);
        }
        long[] copy = Arrays.copyOf(samples, size);
        Arrays.sort(copy);
        return new Snapshot(
                size,
                copy[percentileIndex(copy.length, 50)],
                copy[percentileIndex(copy.length, 95)],
                copy[percentileIndex(copy.length, 99)],
                copy[copy.length - 1],
                dropped);
    }

    private static int percentileIndex(int n, int pct) {
        if (n <= 1) {
            return 0;
        }
        int idx = (int) Math.ceil(n * (pct / 100.0)) - 1;
        return Math.min(n - 1, Math.max(0, idx));
    }

    public record Snapshot(long count, long p50Nanos, long p95Nanos, long p99Nanos, long maxNanos, long dropped) {}
}
