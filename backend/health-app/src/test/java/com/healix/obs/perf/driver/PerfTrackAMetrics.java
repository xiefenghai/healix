package com.healix.obs.perf.driver;

import java.util.concurrent.atomic.AtomicLong;

/**
 * A 轨：真实 Mode-M Pipeline 指标。ACCEPTED ≠ WRITTEN。
 */
public final class PerfTrackAMetrics {

    public final AtomicLong requestsAttempted = new AtomicLong();
    public final AtomicLong requestSuccess = new AtomicLong();
    public final AtomicLong requestFailed = new AtomicLong();
    public final AtomicLong coreAccepted = new AtomicLong();
    public final AtomicLong coreRejected = new AtomicLong();
    public final AtomicLong detailOfferAccepted = new AtomicLong();
    public final AtomicLong detailOfferRejected = new AtomicLong();
    public final AtomicLong detailOfferNotSampled = new AtomicLong();
    public final AtomicLong exceptions = new AtomicLong();
    public final AtomicLong timeouts = new AtomicLong();
    public final AtomicLong peakCoreDepth = new AtomicLong();
    public final AtomicLong peakSampleDepth = new AtomicLong();
    public final AtomicLong peakKeepDepth = new AtomicLong();
    public final AtomicLong peakStaging = new AtomicLong();
    public final AtomicLong peakRegistry = new AtomicLong();

    private volatile long detailsPersisted;
    private volatile long coreHeadersPersisted;
    private volatile long queueDroppedSample;
    private volatile long queueDroppedCore;
    private volatile long queueDroppedKeep;
    private volatile long detailShutdownDiscarded;
    private volatile long writeFail;
    private final PerfLatencyStats offerLatency = new PerfLatencyStats();

    public void recordOfferLatency(long nanos) {
        offerLatency.record(nanos);
    }

    public void observeDepths(int core, int sample, int keep, int staging, int registry) {
        max(peakCoreDepth, core);
        max(peakSampleDepth, sample);
        max(peakKeepDepth, keep);
        max(peakStaging, staging);
        max(peakRegistry, registry);
    }

    public void setEndOfRunPersistence(
            long headers, long details, long qSample, long qCore, long qKeep, long shutdownDiscard, long writeFail) {
        this.coreHeadersPersisted = headers;
        this.detailsPersisted = details;
        this.queueDroppedSample = qSample;
        this.queueDroppedCore = qCore;
        this.queueDroppedKeep = qKeep;
        this.detailShutdownDiscarded = shutdownDiscard;
        this.writeFail = writeFail;
    }

    public PerfLatencyStats.Snapshot latency() {
        return offerLatency.snapshot();
    }

    public long detailsPersisted() {
        return detailsPersisted;
    }

    public long coreHeadersPersisted() {
        return coreHeadersPersisted;
    }

    public long queueDroppedSample() {
        return queueDroppedSample;
    }

    public long queueDroppedCore() {
        return queueDroppedCore;
    }

    public long queueDroppedKeep() {
        return queueDroppedKeep;
    }

    public long detailShutdownDiscarded() {
        return detailShutdownDiscarded;
    }

    public long writeFail() {
        return writeFail;
    }

    /** 入队成功率：detail ACCEPTED / (ACCEPTED+REJECTED)；不含 NOT_SAMPLED 作成功。 */
    public double detailEnqueueSuccessRate() {
        long ok = detailOfferAccepted.get();
        long bad = detailOfferRejected.get();
        long den = ok + bad;
        return den == 0 ? 0.0 : (double) ok / den;
    }

    /** 持久化成功率：已写入明细 / 尝试的明细 offer（含拒绝）；不得用 ACCEPTED 代替。 */
    public double detailPersistSuccessRate(long detailAttempts) {
        if (detailAttempts <= 0) {
            return 0.0;
        }
        return (double) detailsPersisted / detailAttempts;
    }

    private static void max(AtomicLong target, long value) {
        long cur;
        do {
            cur = target.get();
            if (value <= cur) {
                return;
            }
        } while (!target.compareAndSet(cur, value));
    }
}
