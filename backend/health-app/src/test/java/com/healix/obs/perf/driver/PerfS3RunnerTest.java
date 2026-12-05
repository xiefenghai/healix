package com.healix.obs.perf.driver;

import com.healix.obs.perf.modem.ModeMEnvironment;
import com.healix.obs.perf.modem.ModeMIsolationGuard;
import com.healix.obs.perf.modem.ModeMIsolationViolation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Phase 3-B.0-PERF-1-S3：Mode-M / 仅 A 轨 / S3_BURST 预设（并发2、请求30、突发×3/50ms、M=1,T=1）。
 *
 * <p>不扩展 S4～S7；不连外部资源；不冻容量；不开生产成功明细。
 */
class PerfS3RunnerTest {

    static final Path DOC_DIR =
            Path.of("..", "..", "docs", "observability", "s3").toAbsolutePath().normalize();
    static final Path MODULE_OUT = Path.of("target", "perf-s3-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void s3BurstModeMTrackAOnly() throws Exception {
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort S3: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_DIR);

        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S3_BURST)
                .trackB(false)
                .outputDir(MODULE_OUT)
                .build();

        assertEquals(PerfScenario.S3_BURST, cfg.scenario());
        assertEquals(2, cfg.concurrency());
        assertEquals(30, cfg.maxRequests());
        assertEquals(3.0, cfg.burstMultiplier());
        assertEquals(50, cfg.burstWindowMs());
        assertEquals(1, cfg.modelsPerTrace());
        assertEquals(1, cfg.toolsPerTrace());
        assertFalse(cfg.trackB());

        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertNull(ModeMEnvironment.active());
        // 突发窗口内可能加速消耗序号；attempted 以驱动计数为准，不得超过安全阀且应 ≥ maxRequests 目标消耗逻辑
        long attempted = result.trackA().requestsAttempted.get();
        assertTrue(attempted >= 30, "attempted=" + attempted);
        // 硬上限：突发倍数可能导致短窗内多发，但 requestSeq 仍受 maxRequests 约束
        assertTrue(attempted <= 30 * 3, "attempted exceeded burst ceiling attempted=" + attempted);

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> json = new PerfRunResultStore().load(saved);
        Path docJson = DOC_DIR.resolve("PERF1_S3_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));
        assertEquals("S3_BURST", json.get("scenario"));
        assertNotNull(json.get("runId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> a = (Map<String, Object>) json.get("trackA");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        long success = ((Number) a.get("requestSuccess")).longValue();
        long failed = ((Number) a.get("requestFailed")).longValue();
        assertEquals(((Number) a.get("requestsAttempted")).longValue(), success + failed);
        assertEquals(0.0, ((Number) a.get("exceptions")).doubleValue(), 0.001);
        long p50 = ((Number) a.get("latencyP50Nanos")).longValue();
        long p95 = ((Number) a.get("latencyP95Nanos")).longValue();
        long p99 = ((Number) a.get("latencyP99Nanos")).longValue();
        assertTrue(p50 <= p95 && p95 <= p99);

        long detailAccepted = ((Number) a.get("detailOfferAccepted")).longValue();
        long detailPersisted = ((Number) a.get("detailsPersisted")).longValue();
        // 口径：每请求 M+T=2；persisted 为明细行数
        assertNotNull(a.get("detailEnqueueSuccessRate"));
        assertNotNull(a.get("detailPersistSuccessRate"));
        assertTrue(detailAccepted >= 0 && detailPersisted >= 0);

        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) json.get("trackB");
        assertEquals(false, b.get("enabled"));
        assertEquals(false, b.get("simulated"));
        assertFalse(b.containsKey("simulatedL2Complete"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        String summary = """
                isolation=PASS
                scenario=S3_BURST
                runId=%s
                concurrency=2
                maxRequests=30
                burstMultiplier=3.0
                burstWindowMs=50
                modelsPerTrace=1
                toolsPerTrace=1
                detailsPerRequestExpected=2
                trackB=false
                requestsAttempted=%s
                requestSuccess=%s
                requestFailed=%s
                throughputRps=%s
                wallMillis=%s
                latencyP50Nanos=%s
                latencyP95Nanos=%s
                latencyP99Nanos=%s
                exceptions=%s
                peakCoreDepth=%s
                peakSampleDepth=%s
                peakKeepDepth=%s
                peakStaging=%s
                peakRegistry=%s
                writeFail=%s
                detailShutdownDiscarded=%s
                detailsPersisted=%s
                detailOfferAccepted=%s
                detailPersistNote=persisted_is_detail_rows; expected_approx_requests*(M+T)
                latencyTailNote=retain_P95_P99_vs_P50_under_burst
                jsonModule=%s
                jsonDoc=%s
                modeMActiveAfter=%s
                """.formatted(
                json.get("runId"),
                a.get("requestsAttempted"),
                a.get("requestSuccess"),
                a.get("requestFailed"),
                json.get("throughputRps"),
                json.get("wallMillis"),
                a.get("latencyP50Nanos"),
                a.get("latencyP95Nanos"),
                a.get("latencyP99Nanos"),
                a.get("exceptions"),
                a.get("peakCoreDepth"),
                a.get("peakSampleDepth"),
                a.get("peakKeepDepth"),
                a.get("peakStaging"),
                a.get("peakRegistry"),
                a.get("writeFail"),
                a.get("detailShutdownDiscarded"),
                a.get("detailsPersisted"),
                a.get("detailOfferAccepted"),
                saved.toAbsolutePath(),
                docJson,
                ModeMEnvironment.active());
        Files.writeString(MODULE_OUT.resolve("PERF1_S3_SUMMARY.txt"), summary);
        Files.writeString(DOC_DIR.resolve("PERF1_S3_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }
}
