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
 * Phase 3-B.0-PERF-1-S2：Mode-M / 仅 A 轨 / S2_PEAK 预设负载（并发4、请求40、M=2,T=2、无突发）。
 *
 * <p>不扩展 S3～S7；不连外部资源；不冻容量；不开生产成功明细。
 */
class PerfS2RunnerTest {

    static final Path DOC_DIR =
            Path.of("..", "..", "docs", "observability", "s2").toAbsolutePath().normalize();
    static final Path MODULE_OUT = Path.of("target", "perf-s2-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void s2PeakModeMTrackAOnly() throws Exception {
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort S2: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_DIR);

        // S2 预设负载；仅强制 trackB=false（本批评审要求仅 A 轨）
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S2_PEAK)
                .trackB(false)
                .outputDir(MODULE_OUT)
                .build();

        assertEquals(PerfScenario.S2_PEAK, cfg.scenario());
        assertEquals(4, cfg.concurrency());
        assertEquals(40, cfg.maxRequests());
        assertEquals(1.0, cfg.burstMultiplier());
        assertEquals(2, cfg.modelsPerTrace());
        assertEquals(2, cfg.toolsPerTrace());
        assertFalse(cfg.trackB());

        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertNull(ModeMEnvironment.active());
        assertEquals(40, result.trackA().requestsAttempted.get());

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> json = new PerfRunResultStore().load(saved);
        Path docJson = DOC_DIR.resolve("PERF1_S2_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));
        assertEquals("S2_PEAK", json.get("scenario"));
        assertNotNull(json.get("runId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> a = (Map<String, Object>) json.get("trackA");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        assertEquals(40.0, ((Number) a.get("requestsAttempted")).doubleValue(), 0.001);
        long success = ((Number) a.get("requestSuccess")).longValue();
        long failed = ((Number) a.get("requestFailed")).longValue();
        assertEquals(40, success + failed);
        assertEquals(0.0, ((Number) a.get("exceptions")).doubleValue(), 0.001);
        assertTrue(((Number) a.get("latencyP50Nanos")).longValue()
                <= ((Number) a.get("latencyP95Nanos")).longValue());
        assertTrue(((Number) a.get("latencyP95Nanos")).longValue()
                <= ((Number) a.get("latencyP99Nanos")).longValue());

        // 明细口径：每请求 M+T=4 → 期望 offer/persist 上限 160（若全成功）
        long detailAccepted = ((Number) a.get("detailOfferAccepted")).longValue();
        long detailPersisted = ((Number) a.get("detailsPersisted")).longValue();
        assertTrue(detailAccepted <= 160);
        assertTrue(a.containsKey("detailEnqueueSuccessRate"));
        assertTrue(a.containsKey("detailPersistSuccessRate"));
        assertDetailMetricsSeparated(detailAccepted, detailPersisted, a);

        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) json.get("trackB");
        assertEquals(false, b.get("enabled"));
        assertEquals(false, b.get("simulated"));
        assertFalse(b.containsKey("simulatedL2Complete"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        String summary = """
                isolation=PASS
                scenario=S2_PEAK
                runId=%s
                concurrency=4
                maxRequests=40
                modelsPerTrace=2
                toolsPerTrace=2
                detailsPerRequestExpected=4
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
                peakCoreDepth=%s
                peakSampleDepth=%s
                peakKeepDepth=%s
                peakStaging=%s
                peakRegistry=%s
                writeFail=%s
                detailShutdownDiscarded=%s
                detailsPersisted=%s
                detailOfferAccepted=%s
                detailPersistNote=persisted_is_detail_rows_not_request_count; expected_up_to_requests*(M+T)=160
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
        Files.writeString(MODULE_OUT.resolve("PERF1_S2_SUMMARY.txt"), summary);
        Files.writeString(DOC_DIR.resolve("PERF1_S2_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }

    /** 确保入队与持久化字段分列存在（禁止混成单一成功率字段）。 */
    private static void assertDetailMetricsSeparated(long accepted, long persisted, Map<String, Object> a) {
        assertNotNull(a.get("detailOfferAccepted"));
        assertNotNull(a.get("detailsPersisted"));
        assertNotNull(a.get("detailEnqueueSuccessRate"));
        assertNotNull(a.get("detailPersistSuccessRate"));
        assertTrue(accepted >= 0 && persisted >= 0);
    }
}
