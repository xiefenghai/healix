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
 * Phase 3-B.0-PERF-1-S1：Mode-M / 仅 A 轨 / S1_NORMAL（并发1、请求100、无突发）。
 *
 * <p>不扩展 S2～S7；不连外部资源；不冻容量；不开生产成功明细。
 */
class PerfS1RunnerTest {

    static final Path DOC_DIR =
            Path.of("..", "..", "docs", "observability", "s1").toAbsolutePath().normalize();
    static final Path MODULE_OUT = Path.of("target", "perf-s1-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void s1NormalModeMTrackAOnly() throws Exception {
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort S1: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_DIR);

        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .maxRequests(100)
                .durationMs(0)
                .burstMultiplier(1.0)
                .burstWindowMs(0)
                .modelsPerTrace(1)
                .toolsPerTrace(1)
                .pauseWriter(false)
                .writerDelayMs(0)
                .shutdownAtEnd(false)
                .injectDetailWriteFailure(false)
                .trackB(false)
                .offerTimeoutMs(0)
                .outputDir(MODULE_OUT)
                .build();

        assertEquals(PerfScenario.S1_NORMAL, cfg.scenario());
        assertEquals(1, cfg.concurrency());
        assertEquals(100, cfg.maxRequests());
        assertEquals(1.0, cfg.burstMultiplier());
        assertFalse(cfg.trackB());

        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertNull(ModeMEnvironment.active());
        assertEquals(100, result.trackA().requestsAttempted.get());

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> json = new PerfRunResultStore().load(saved);
        Path docJson = DOC_DIR.resolve("PERF1_S1_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));
        assertEquals("S1_NORMAL", json.get("scenario"));
        assertNotNull(json.get("runId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> a = (Map<String, Object>) json.get("trackA");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        assertEquals(100.0, ((Number) a.get("requestsAttempted")).doubleValue(), 0.001);
        long success = ((Number) a.get("requestSuccess")).longValue();
        long failed = ((Number) a.get("requestFailed")).longValue();
        assertEquals(100, success + failed);
        assertEquals(0.0, ((Number) a.get("exceptions")).doubleValue(), 0.001);
        assertNotNull(a.get("latencyP50Nanos"));
        assertNotNull(a.get("latencyP95Nanos"));
        assertNotNull(a.get("latencyP99Nanos"));
        assertTrue(((Number) a.get("latencyP50Nanos")).longValue()
                <= ((Number) a.get("latencyP95Nanos")).longValue());
        assertTrue(((Number) a.get("latencyP95Nanos")).longValue()
                <= ((Number) a.get("latencyP99Nanos")).longValue());
        assertNotNull(a.get("peakCoreDepth"));
        assertNotNull(a.get("peakSampleDepth"));
        assertNotNull(a.get("peakRegistry"));
        assertNotNull(a.get("writeFail"));
        assertNotNull(a.get("detailShutdownDiscarded"));
        assertNotNull(a.get("detailsPersisted"));
        // 入队 ≠ 持久化混用检查：两字段均独立存在
        assertTrue(a.containsKey("detailOfferAccepted"));
        assertTrue(a.containsKey("detailsPersisted"));
        assertTrue(a.containsKey("detailEnqueueSuccessRate"));
        assertTrue(a.containsKey("detailPersistSuccessRate"));

        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) json.get("trackB");
        assertEquals(false, b.get("enabled"));
        assertEquals(false, b.get("simulated"));
        assertFalse(b.containsKey("simulatedL2Complete"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        String summary = """
                isolation=PASS
                scenario=S1_NORMAL
                runId=%s
                concurrency=1
                maxRequests=100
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
        Files.writeString(MODULE_OUT.resolve("PERF1_S1_SUMMARY.txt"), summary);
        Files.writeString(DOC_DIR.resolve("PERF1_S1_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }
}
