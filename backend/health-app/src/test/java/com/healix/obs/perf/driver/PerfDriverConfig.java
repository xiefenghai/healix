package com.healix.obs.perf.driver;

import java.nio.file.Path;
import java.util.Objects;

/**
 * 负载驱动参数。须通过 {@link #validate()}；上限为工具安全阀，<strong>不是</strong>容量冻结结论。
 */
public final class PerfDriverConfig {

    /** 工具安全阀：防止误开超大并发（非 ObservationLimits 定容）。 */
    public static final int SAFETY_MAX_CONCURRENCY = 64;
    public static final long SAFETY_MAX_DURATION_MS = 60_000L;
    public static final long SAFETY_MAX_REQUESTS = 10_000L;

    private final PerfScenario scenario;
    private final int concurrency;
    private final long durationMs;
    private final long maxRequests;
    private final double burstMultiplier;
    private final long burstWindowMs;
    private final int modelsPerTrace;
    private final int toolsPerTrace;
    private final boolean pauseWriter;
    private final long writerDelayMs;
    private final boolean shutdownAtEnd;
    private final boolean injectDetailWriteFailure;
    private final boolean trackB;
    private final long offerTimeoutMs;
    private final Path outputDir;

    private PerfDriverConfig(Builder b) {
        this.scenario = b.scenario;
        this.concurrency = b.concurrency;
        this.durationMs = b.durationMs;
        this.maxRequests = b.maxRequests;
        this.burstMultiplier = b.burstMultiplier;
        this.burstWindowMs = b.burstWindowMs;
        this.modelsPerTrace = b.modelsPerTrace;
        this.toolsPerTrace = b.toolsPerTrace;
        this.pauseWriter = b.pauseWriter;
        this.writerDelayMs = b.writerDelayMs;
        this.shutdownAtEnd = b.shutdownAtEnd;
        this.injectDetailWriteFailure = b.injectDetailWriteFailure;
        this.trackB = b.trackB;
        this.offerTimeoutMs = b.offerTimeoutMs;
        this.outputDir = b.outputDir;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static Builder preset(PerfScenario scenario) {
        Builder b = builder().scenario(scenario);
        scenario.applyDefaults(b);
        return b;
    }

    public void validate() {
        if (scenario == null) {
            throw new IllegalArgumentException("scenario required");
        }
        if (concurrency < 1 || concurrency > SAFETY_MAX_CONCURRENCY) {
            throw new IllegalArgumentException(
                    "concurrency must be 1.." + SAFETY_MAX_CONCURRENCY + " (safety valve)");
        }
        if (durationMs < 0 || durationMs > SAFETY_MAX_DURATION_MS) {
            throw new IllegalArgumentException(
                    "durationMs must be 0.." + SAFETY_MAX_DURATION_MS + " (safety valve)");
        }
        if (maxRequests < 0 || maxRequests > SAFETY_MAX_REQUESTS) {
            throw new IllegalArgumentException(
                    "maxRequests must be 0.." + SAFETY_MAX_REQUESTS + " (safety valve)");
        }
        if (durationMs == 0 && maxRequests == 0) {
            throw new IllegalArgumentException("durationMs or maxRequests must be > 0");
        }
        if (burstMultiplier < 1.0 || burstMultiplier > 20.0) {
            throw new IllegalArgumentException("burstMultiplier must be 1.0..20.0");
        }
        if (burstWindowMs < 0) {
            throw new IllegalArgumentException("burstWindowMs must be >= 0");
        }
        if (burstMultiplier > 1.0 && burstWindowMs <= 0) {
            throw new IllegalArgumentException("burstWindowMs required when burstMultiplier > 1");
        }
        if (modelsPerTrace < 0 || modelsPerTrace > 16) {
            throw new IllegalArgumentException("modelsPerTrace must be 0..16");
        }
        if (toolsPerTrace < 0 || toolsPerTrace > 32) {
            throw new IllegalArgumentException("toolsPerTrace must be 0..32");
        }
        if (writerDelayMs < 0 || writerDelayMs > 1_000) {
            throw new IllegalArgumentException("writerDelayMs must be 0..1000");
        }
        if (offerTimeoutMs < 0 || offerTimeoutMs > 30_000) {
            throw new IllegalArgumentException("offerTimeoutMs must be 0..30000");
        }
        Objects.requireNonNull(outputDir, "outputDir");
    }

    public PerfScenario scenario() {
        return scenario;
    }

    public int concurrency() {
        return concurrency;
    }

    public long durationMs() {
        return durationMs;
    }

    public long maxRequests() {
        return maxRequests;
    }

    public double burstMultiplier() {
        return burstMultiplier;
    }

    public long burstWindowMs() {
        return burstWindowMs;
    }

    public int modelsPerTrace() {
        return modelsPerTrace;
    }

    public int toolsPerTrace() {
        return toolsPerTrace;
    }

    public boolean pauseWriter() {
        return pauseWriter;
    }

    public long writerDelayMs() {
        return writerDelayMs;
    }

    public boolean shutdownAtEnd() {
        return shutdownAtEnd;
    }

    public boolean injectDetailWriteFailure() {
        return injectDetailWriteFailure;
    }

    public boolean trackB() {
        return trackB;
    }

    public long offerTimeoutMs() {
        return offerTimeoutMs;
    }

    public Path outputDir() {
        return outputDir;
    }

    public static final class Builder {
        private PerfScenario scenario = PerfScenario.S1_NORMAL;
        private int concurrency = 2;
        private long durationMs = 0;
        private long maxRequests = 20;
        private double burstMultiplier = 1.0;
        private long burstWindowMs = 0;
        private int modelsPerTrace = 1;
        private int toolsPerTrace = 1;
        private boolean pauseWriter = false;
        private long writerDelayMs = 0;
        private boolean shutdownAtEnd = false;
        private boolean injectDetailWriteFailure = false;
        private boolean trackB = true;
        private long offerTimeoutMs = 0;
        private Path outputDir = Path.of("build", "perf-driver-results");

        public Builder scenario(PerfScenario scenario) {
            this.scenario = scenario;
            return this;
        }

        public Builder concurrency(int concurrency) {
            this.concurrency = concurrency;
            return this;
        }

        public Builder durationMs(long durationMs) {
            this.durationMs = durationMs;
            return this;
        }

        public Builder maxRequests(long maxRequests) {
            this.maxRequests = maxRequests;
            return this;
        }

        public Builder burstMultiplier(double burstMultiplier) {
            this.burstMultiplier = burstMultiplier;
            return this;
        }

        public Builder burstWindowMs(long burstWindowMs) {
            this.burstWindowMs = burstWindowMs;
            return this;
        }

        public Builder modelsPerTrace(int modelsPerTrace) {
            this.modelsPerTrace = modelsPerTrace;
            return this;
        }

        public Builder toolsPerTrace(int toolsPerTrace) {
            this.toolsPerTrace = toolsPerTrace;
            return this;
        }

        public Builder pauseWriter(boolean pauseWriter) {
            this.pauseWriter = pauseWriter;
            return this;
        }

        public Builder writerDelayMs(long writerDelayMs) {
            this.writerDelayMs = writerDelayMs;
            return this;
        }

        public Builder shutdownAtEnd(boolean shutdownAtEnd) {
            this.shutdownAtEnd = shutdownAtEnd;
            return this;
        }

        public Builder injectDetailWriteFailure(boolean injectDetailWriteFailure) {
            this.injectDetailWriteFailure = injectDetailWriteFailure;
            return this;
        }

        public Builder trackB(boolean trackB) {
            this.trackB = trackB;
            return this;
        }

        public Builder offerTimeoutMs(long offerTimeoutMs) {
            this.offerTimeoutMs = offerTimeoutMs;
            return this;
        }

        public Builder outputDir(Path outputDir) {
            this.outputDir = outputDir;
            return this;
        }

        public PerfDriverConfig build() {
            PerfDriverConfig cfg = new PerfDriverConfig(this);
            cfg.validate();
            return cfg;
        }
    }
}
