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
 * Phase 3-B.0-PERF-1-S5：Mode-M / 仅 A 轨 / S5_DB_UNAVAILABLE 预设
 * （并发2、请求20、M=1,T=1、injectDetailWriteFailure=true — 内存 FailMode，非外部 DB）。
 *
 * <p>不扩展 S6～S7；不加队满钩子；不改生产 Limits；不连外部资源。
 */
class PerfS5RunnerTest {

    static final Path DOC_DIR =
            Path.of("..", "..", "docs", "observability", "s5").toAbsolutePath().normalize();
    static final Path MODULE_OUT = Path.of("target", "perf-s5-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void s5WriteFailureModeMTrackAOnly() throws Exception {
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort S5: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_DIR);

        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S5_DB_UNAVAILABLE)
                .trackB(false)
                .outputDir(MODULE_OUT)
                .build();

        assertEquals(PerfScenario.S5_DB_UNAVAILABLE, cfg.scenario());
        assertEquals(2, cfg.concurrency());
        assertEquals(20, cfg.maxRequests());
        assertEquals(1.0, cfg.burstMultiplier());
        assertEquals(1, cfg.modelsPerTrace());
        assertEquals(1, cfg.toolsPerTrace());
        assertTrue(cfg.injectDetailWriteFailure());
        assertFalse(cfg.pauseWriter());
        assertFalse(cfg.trackB());

        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertNull(ModeMEnvironment.active());
        assertEquals(20, result.trackA().requestsAttempted.get());

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> json = new PerfRunResultStore().load(saved);
        Path docJson = DOC_DIR.resolve("PERF1_S5_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));
        assertEquals("S5_DB_UNAVAILABLE", json.get("scenario"));
        assertNotNull(json.get("runId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> a = (Map<String, Object>) json.get("trackA");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        long attempted = ((Number) a.get("requestsAttempted")).longValue();
        long success = ((Number) a.get("requestSuccess")).longValue();
        long failed = ((Number) a.get("requestFailed")).longValue();
        assertEquals(20, attempted);
        assertEquals(attempted, success + failed);
        // 观测写失败不得拖垮统计线程：exceptions 应为 0（失败计入 writeFail / 低持久化）
        assertEquals(0.0, ((Number) a.get("exceptions")).doubleValue(), 0.001);

        long p50 = ((Number) a.get("latencyP50Nanos")).longValue();
        long p95 = ((Number) a.get("latencyP95Nanos")).longValue();
        long p99 = ((Number) a.get("latencyP99Nanos")).longValue();
        assertTrue(p50 <= p95 && p95 <= p99);

        long detailAccepted = ((Number) a.get("detailOfferAccepted")).longValue();
        long detailPersisted = ((Number) a.get("detailsPersisted")).longValue();
        long writeFail = ((Number) a.get("writeFail")).longValue();
        // S5：写失败注入 → persisted 应明显低于 accepted，或 writeFail>0
        assertTrue(
                detailPersisted < detailAccepted || writeFail > 0,
                "expected write-failure signal persisted=" + detailPersisted
                        + " accepted=" + detailAccepted + " writeFail=" + writeFail);
        assertNotNull(a.get("detailEnqueueSuccessRate"));
        assertNotNull(a.get("detailPersistSuccessRate"));

        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) json.get("trackB");
        assertEquals(false, b.get("enabled"));
        assertEquals(false, b.get("simulated"));
        assertFalse(b.containsKey("simulatedL2Complete"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        String summary = """
                isolation=PASS
                scenario=S5_DB_UNAVAILABLE
                runId=%s
                concurrency=2
                maxRequests=20
                modelsPerTrace=1
                toolsPerTrace=1
                detailsPerRequestExpected=2
                injectDetailWriteFailure=true
                injectNote=InMemory_FailMode_NOT_external_DB
                burstMultiplier=1.0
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
                detailOfferAccepted=%s
                detailsPersisted=%s
                writeFail=%s
                detailShutdownDiscarded=%s
                peakCoreDepth=%s
                peakSampleDepth=%s
                peakRegistry=%s
                queueDroppedSample=%s
                queueDroppedCore=%s
                detailPersistNote=persisted_rows_not_requests; expect_lt_accepted_under_inject
                latencyTailNote=retain_P95_P99_vs_P50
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
                a.get("detailOfferAccepted"),
                a.get("detailsPersisted"),
                a.get("writeFail"),
                a.get("detailShutdownDiscarded"),
                a.get("peakCoreDepth"),
                a.get("peakSampleDepth"),
                a.get("peakRegistry"),
                a.get("queueDroppedSample"),
                a.get("queueDroppedCore"),
                saved.toAbsolutePath(),
                docJson,
                ModeMEnvironment.active());
        Files.writeString(MODULE_OUT.resolve("PERF1_S5_SUMMARY.txt"), summary);
        Files.writeString(DOC_DIR.resolve("PERF1_S5_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }
}
