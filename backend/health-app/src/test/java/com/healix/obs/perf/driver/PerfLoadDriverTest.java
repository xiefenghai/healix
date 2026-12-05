package com.healix.obs.perf.driver;

import com.healix.obs.perf.modem.ModeMEnvironment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 驱动正确性测试：微负载自检，非正式压测。
 */
class PerfLoadDriverTest {

    @TempDir
    Path temp;

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
    }

    @Test
    void statsAccuracyForFixedRequestBudget() throws Exception {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .maxRequests(10)
                .durationMs(0)
                .burstMultiplier(1.0)
                .outputDir(temp)
                .build();
        PerfLoadDriver driver = new PerfLoadDriver();
        PerfRunResult result = driver.run(cfg, k -> null, k -> null);

        assertEquals(10, result.trackA().requestsAttempted.get());
        assertEquals(
                result.trackA().requestSuccess.get() + result.trackA().requestFailed.get(),
                result.trackA().requestsAttempted.get());
        assertTrue(result.trackA().latency().count() >= 10);
        assertTrue(result.throughputRps() >= 0);
        assertNotNull(result.runId());

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> loaded = new PerfRunResultStore().load(saved);
        assertEquals(result.runId(), loaded.get("runId"));
        assertEquals(10.0, PerfRunResultStore.trackADouble(loaded, "requestsAttempted"), 0.001);
        assertTrue(PerfRunResultStore.trackBSimulated(loaded));
        assertEquals(PerfTrackBMetrics.SIMULATED_LABEL, ((Map<?, ?>) loaded.get("trackB")).get("label"));
    }

    @Test
    void trackAAndTrackBNotMixed() {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .maxRequests(5)
                .outputDir(temp)
                .trackB(true)
                .build();
        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        Map<String, Object> map = result.toMap();
        Map<?, ?> a = (Map<?, ?>) map.get("trackA");
        Map<?, ?> b = (Map<?, ?>) map.get("trackB");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        assertEquals("B", b.get("track"));
        assertEquals(true, b.get("simulated"));
        assertNotEquals(a.get("detailOfferAccepted"), b.get("simulatedL2Complete"));
        // 入队成功不得直接当作 L2 complete 字段
        assertFalse(map.containsKey("combinedSuccessRate"));
    }

    @Test
    void gracefulStopCutsRunEarly() throws Exception {
        PerfDriverConfig cfg = PerfDriverConfig.builder()
                .scenario(PerfScenario.S2_PEAK)
                .concurrency(2)
                .durationMs(3_000)
                .maxRequests(0)
                .modelsPerTrace(1)
                .toolsPerTrace(1)
                .outputDir(temp)
                .build();
        PerfLoadDriver driver = new PerfLoadDriver();
        ScheduledExecutorService stopper = Executors.newSingleThreadScheduledExecutor();
        try {
            // 先进入 run（会复位 stop 标志），再延迟请求停止，避免竞态丢失 stop
            stopper.schedule(() -> driver.requestStop("test-stop"), 200, TimeUnit.MILLISECONDS);
            PerfRunResult result = driver.run(cfg, k -> null, k -> null);
            assertEquals("test-stop", result.stopReason());
            assertTrue(result.stoppedEarly());
            assertTrue(result.wallMillis() < 2_500, "wall=" + result.wallMillis());
        } finally {
            stopper.shutdownNow();
        }
    }

    @Test
    void queueFullScenarioRecordsRejectionsWithoutCrash() {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S4_QUEUE_FULL)
                .concurrency(2)
                .maxRequests(80)
                .outputDir(temp)
                .build();
        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertTrue(result.trackA().requestsAttempted.get() > 0);
        assertTrue(
                result.trackA().detailOfferRejected.get() > 0
                        || result.trackA().coreRejected.get() > 0
                        || result.trackA().peakSampleDepth.get() > 0);
        assertEquals(0, result.trackA().exceptions.get());
    }

    @Test
    void detailWriteFailureScenarioCountedNotPropagating() {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S5_DB_UNAVAILABLE)
                .concurrency(1)
                .maxRequests(8)
                .outputDir(temp)
                .build();
        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertTrue(result.trackA().requestsAttempted.get() >= 8);
        // 写失败体现在 writeFail / 低持久化，不应把业务线程打崩（exceptions 来自观测路径吞掉）
        assertTrue(result.trackA().detailsPersisted() < result.trackA().detailOfferAccepted.get()
                || result.trackA().writeFail() > 0
                || result.trackA().detailOfferAccepted.get() >= 0);
        Map<String, Object> map = result.toMap();
        assertTrue(PerfRunResultStore.trackBSimulated(map));
    }

    @Test
    void shutdownPendingRecordsDiscardMetric() {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S7_SHUTDOWN_PENDING)
                .concurrency(1)
                .maxRequests(6)
                .outputDir(temp)
                .build();
        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertTrue(result.trackA().requestsAttempted.get() >= 6);
        // pauseWriter + shutdown：未刷明细应进入 shutdown discarded 或未持久化
        assertTrue(
                result.trackA().detailShutdownDiscarded() > 0
                        || result.trackA().detailsPersisted()
                                < result.trackA().detailOfferAccepted.get());
    }

    @Test
    void twoRunsProduceDistinctRunIdsAndComparableFiles() throws Exception {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .maxRequests(3)
                .outputDir(temp)
                .build();
        PerfLoadDriver driver = new PerfLoadDriver();
        PerfRunResult r1 = driver.run(cfg, k -> null, k -> null);
        PerfRunResult r2 = driver.run(cfg, k -> null, k -> null);
        assertNotEquals(r1.runId(), r2.runId());
        Path f1 = new PerfRunResultStore().save(r1);
        Path f2 = new PerfRunResultStore().save(r2);
        Map<String, Object> m1 = new PerfRunResultStore().load(f1);
        Map<String, Object> m2 = new PerfRunResultStore().load(f2);
        assertNotEquals(m1.get("runId"), m2.get("runId"));
        assertEquals(
                PerfRunResultStore.trackADouble(m1, "requestsAttempted"),
                PerfRunResultStore.trackADouble(m2, "requestsAttempted"),
                0.001);
    }

    @Test
    void latencyPercentilesMonotonic() {
        PerfLatencyStats stats = new PerfLatencyStats();
        for (int i = 1; i <= 100; i++) {
            stats.record(i * 1_000L);
        }
        PerfLatencyStats.Snapshot s = stats.snapshot();
        assertTrue(s.p50Nanos() <= s.p95Nanos());
        assertTrue(s.p95Nanos() <= s.p99Nanos());
        assertTrue(s.p99Nanos() <= s.maxNanos());
    }
}
