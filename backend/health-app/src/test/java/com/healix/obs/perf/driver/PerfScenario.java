package com.healix.obs.perf.driver;

/**
 * PERF-0 场景预设（参数为驱动默认值，<strong>非</strong>已验证容量结论，不定容）。
 */
public enum PerfScenario {
    S1_NORMAL,
    S2_PEAK,
    S3_BURST,
    S4_QUEUE_FULL,
    S5_DB_UNAVAILABLE,
    S6_WRITER_BACKLOG,
    S7_SHUTDOWN_PENDING;

    /** 应用到 builder 的预设（微负载默认，供工具/单测；正式压测须另授改参）。 */
    public void applyDefaults(PerfDriverConfig.Builder b) {
        switch (this) {
            case S1_NORMAL -> b.concurrency(2).durationMs(0).maxRequests(20)
                    .burstMultiplier(1.0).modelsPerTrace(1).toolsPerTrace(1)
                    .pauseWriter(false).writerDelayMs(0).shutdownAtEnd(false)
                    .injectDetailWriteFailure(false).trackB(true);
            case S2_PEAK -> b.concurrency(4).durationMs(0).maxRequests(40)
                    .burstMultiplier(1.0).modelsPerTrace(2).toolsPerTrace(2)
                    .pauseWriter(false).writerDelayMs(0).shutdownAtEnd(false)
                    .injectDetailWriteFailure(false).trackB(true);
            case S3_BURST -> b.concurrency(2).durationMs(0).maxRequests(30)
                    .burstMultiplier(3.0).burstWindowMs(50).modelsPerTrace(1).toolsPerTrace(1)
                    .pauseWriter(false).writerDelayMs(0).shutdownAtEnd(false)
                    .injectDetailWriteFailure(false).trackB(true);
            case S4_QUEUE_FULL -> b.concurrency(4).durationMs(0).maxRequests(100)
                    .burstMultiplier(1.0).modelsPerTrace(1).toolsPerTrace(0)
                    .pauseWriter(true).writerDelayMs(0).shutdownAtEnd(false)
                    .injectDetailWriteFailure(false).trackB(true);
            case S5_DB_UNAVAILABLE -> b.concurrency(2).durationMs(0).maxRequests(20)
                    .burstMultiplier(1.0).modelsPerTrace(1).toolsPerTrace(1)
                    .pauseWriter(false).writerDelayMs(0).shutdownAtEnd(false)
                    .injectDetailWriteFailure(true).trackB(true);
            case S6_WRITER_BACKLOG -> b.concurrency(4).durationMs(0).maxRequests(40)
                    .burstMultiplier(1.0).modelsPerTrace(1).toolsPerTrace(1)
                    .pauseWriter(false).writerDelayMs(5).shutdownAtEnd(false)
                    .injectDetailWriteFailure(false).trackB(true);
            case S7_SHUTDOWN_PENDING -> b.concurrency(2).durationMs(0).maxRequests(20)
                    .burstMultiplier(1.0).modelsPerTrace(1).toolsPerTrace(1)
                    .pauseWriter(true).writerDelayMs(0).shutdownAtEnd(true)
                    .injectDetailWriteFailure(false).trackB(true);
        }
    }
}
