package com.healix.obs.perf.driver;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** 单次驱动运行结果（可落盘比较）。 */
public final class PerfRunResult {

    private final String runId;
    private final PerfScenario scenario;
    private final Instant startedAt;
    private final Instant finishedAt;
    private final long wallMillis;
    private final boolean stoppedEarly;
    private final String stopReason;
    private final PerfDriverConfig config;
    private final PerfTrackAMetrics trackA;
    private final PerfTrackBMetrics trackB;
    private final double throughputRps;

    public PerfRunResult(
            String runId,
            PerfScenario scenario,
            Instant startedAt,
            Instant finishedAt,
            long wallMillis,
            boolean stoppedEarly,
            String stopReason,
            PerfDriverConfig config,
            PerfTrackAMetrics trackA,
            PerfTrackBMetrics trackB) {
        this.runId = Objects.requireNonNull(runId);
        this.scenario = Objects.requireNonNull(scenario);
        this.startedAt = Objects.requireNonNull(startedAt);
        this.finishedAt = Objects.requireNonNull(finishedAt);
        this.wallMillis = wallMillis;
        this.stoppedEarly = stoppedEarly;
        this.stopReason = stopReason;
        this.config = Objects.requireNonNull(config);
        this.trackA = Objects.requireNonNull(trackA);
        this.trackB = trackB;
        this.throughputRps =
                wallMillis <= 0
                        ? 0.0
                        : trackA.requestSuccess.get() / (wallMillis / 1000.0);
    }

    public String runId() {
        return runId;
    }

    public PerfScenario scenario() {
        return scenario;
    }

    public Instant startedAt() {
        return startedAt;
    }

    public Instant finishedAt() {
        return finishedAt;
    }

    public long wallMillis() {
        return wallMillis;
    }

    public boolean stoppedEarly() {
        return stoppedEarly;
    }

    public String stopReason() {
        return stopReason;
    }

    public PerfDriverConfig config() {
        return config;
    }

    public PerfTrackAMetrics trackA() {
        return trackA;
    }

    public PerfTrackBMetrics trackB() {
        return trackB;
    }

    public double throughputRps() {
        return throughputRps;
    }

    /** 结构化快照，A/B 分列。 */
    public Map<String, Object> toMap() {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("runId", runId);
        root.put("scenario", scenario.name());
        root.put("startedAt", startedAt.toString());
        root.put("finishedAt", finishedAt.toString());
        root.put("wallMillis", wallMillis);
        root.put("stoppedEarly", stoppedEarly);
        root.put("stopReason", stopReason);
        root.put("throughputRps", throughputRps);
        root.put("mode", "M");
        root.put("capacityFrozen", false);
        root.put("successDetailCollectionProduction", false);

        Map<String, Object> cfg = new LinkedHashMap<>();
        cfg.put("concurrency", config.concurrency());
        cfg.put("durationMs", config.durationMs());
        cfg.put("maxRequests", config.maxRequests());
        cfg.put("burstMultiplier", config.burstMultiplier());
        cfg.put("burstWindowMs", config.burstWindowMs());
        cfg.put("modelsPerTrace", config.modelsPerTrace());
        cfg.put("toolsPerTrace", config.toolsPerTrace());
        cfg.put("pauseWriter", config.pauseWriter());
        cfg.put("writerDelayMs", config.writerDelayMs());
        cfg.put("shutdownAtEnd", config.shutdownAtEnd());
        cfg.put("injectDetailWriteFailure", config.injectDetailWriteFailure());
        cfg.put("trackB", config.trackB());
        cfg.put("offerTimeoutMs", config.offerTimeoutMs());
        root.put("config", cfg);

        PerfLatencyStats.Snapshot lat = trackA.latency();
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("track", "A");
        a.put("source", "REAL_MODE_M_PIPELINE");
        a.put("requestsAttempted", trackA.requestsAttempted.get());
        a.put("requestSuccess", trackA.requestSuccess.get());
        a.put("requestFailed", trackA.requestFailed.get());
        a.put("coreAccepted", trackA.coreAccepted.get());
        a.put("coreRejected", trackA.coreRejected.get());
        a.put("detailOfferAccepted", trackA.detailOfferAccepted.get());
        a.put("detailOfferRejected", trackA.detailOfferRejected.get());
        a.put("detailOfferNotSampled", trackA.detailOfferNotSampled.get());
        a.put("detailEnqueueSuccessRate", trackA.detailEnqueueSuccessRate());
        a.put("detailsPersisted", trackA.detailsPersisted());
        a.put("coreHeadersPersisted", trackA.coreHeadersPersisted());
        a.put(
                "detailPersistSuccessRate",
                trackA.detailPersistSuccessRate(
                        trackA.detailOfferAccepted.get()
                                + trackA.detailOfferRejected.get()
                                + trackA.detailOfferNotSampled.get()));
        a.put("exceptions", trackA.exceptions.get());
        a.put("timeouts", trackA.timeouts.get());
        a.put("peakCoreDepth", trackA.peakCoreDepth.get());
        a.put("peakSampleDepth", trackA.peakSampleDepth.get());
        a.put("peakKeepDepth", trackA.peakKeepDepth.get());
        a.put("peakStaging", trackA.peakStaging.get());
        a.put("peakRegistry", trackA.peakRegistry.get());
        a.put("queueDroppedSample", trackA.queueDroppedSample());
        a.put("queueDroppedCore", trackA.queueDroppedCore());
        a.put("queueDroppedKeep", trackA.queueDroppedKeep());
        a.put("detailShutdownDiscarded", trackA.detailShutdownDiscarded());
        a.put("writeFail", trackA.writeFail());
        a.put("latencySampleCount", lat.count());
        a.put("latencyP50Nanos", lat.p50Nanos());
        a.put("latencyP95Nanos", lat.p95Nanos());
        a.put("latencyP99Nanos", lat.p99Nanos());
        a.put("latencyMaxNanos", lat.maxNanos());
        root.put("trackA", a);

        Map<String, Object> b = new LinkedHashMap<>();
        b.put("track", "B");
        if (trackB != null) {
            b.put("enabled", true);
            b.put("simulated", PerfTrackBMetrics.SIMULATED);
            b.put("label", PerfTrackBMetrics.SIMULATED_LABEL);
            b.put("note", "不得与 trackA 混算；不得称为生产 L2 COMPLETE");
            b.put("tracesOpened", trackB.tracesOpened.get());
            b.put("simulatedL2Complete", trackB.simulatedL2Complete.get());
            b.put("simulatedL2Partial", trackB.simulatedL2Partial.get());
            b.put("simulatedL2Unknown", trackB.simulatedL2Unknown.get());
            b.put("simulatedL2CompleteRate", trackB.simulatedL2CompleteRate());
            b.put("simulatedQueueDropMarked", trackB.simulatedQueueDropMarked.get());
        } else {
            b.put("enabled", false);
            b.put("simulated", false);
            b.put("note", "trackB disabled for this run; no simulated L2 metrics");
        }
        root.put("trackB", b);
        return root;
    }
}
