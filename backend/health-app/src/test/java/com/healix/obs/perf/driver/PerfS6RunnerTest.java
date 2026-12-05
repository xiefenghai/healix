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
 * Phase 3-B.0-PERF-1-S6：Mode-M / 仅 A 轨 / S6_WRITER_BACKLOG 预设
 * （并发4、请求40、M=1,T=1、writerDelayMs=5）。
 *
 * <p>不扩展 S7；不连外部资源；不冻容量；不开生产成功明细。
 */
class PerfS6RunnerTest {

    static final Path DOC_DIR =
            Path.of("..", "..", "docs", "observability", "s6").toAbsolutePath().normalize();
    static final Path MODULE_OUT = Path.of("target", "perf-s6-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void s6WriterBacklogModeMTrackAOnly() throws Exception {
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort S6: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_DIR);

        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S6_WRITER_BACKLOG)
                .trackB(false)
                .outputDir(MODULE_OUT)
                .build();

        assertEquals(PerfScenario.S6_WRITER_BACKLOG, cfg.scenario());
        assertEquals(4, cfg.concurrency());
        assertEquals(40, cfg.maxRequests());
        assertEquals(1.0, cfg.burstMultiplier());
        assertEquals(1, cfg.modelsPerTrace());
        assertEquals(1, cfg.toolsPerTrace());
        assertEquals(5, cfg.writerDelayMs());
        assertFalse(cfg.pauseWriter());
        assertFalse(cfg.injectDetailWriteFailure());
        assertFalse(cfg.trackB());

        PerfRunResult result = new PerfLoadDriver().run(cfg, k -> null, k -> null);
        assertNull(ModeMEnvironment.active());
        assertEquals(40, result.trackA().requestsAttempted.get());

        Path saved = new PerfRunResultStore().save(result);
        Map<String, Object> json = new PerfRunResultStore().load(saved);
        Path docJson = DOC_DIR.resolve("PERF1_S6_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));
        assertEquals("S6_WRITER_BACKLOG", json.get("scenario"));
        assertNotNull(json.get("runId"));

        @SuppressWarnings("unchecked")
        Map<String, Object> a = (Map<String, Object>) json.get("trackA");
        assertEquals("A", a.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", a.get("source"));
        long attempted = ((Number) a.get("requestsAttempted")).longValue();
        long success = ((Number) a.get("requestSuccess")).longValue();
        long failed = ((Number) a.get("requestFailed")).longValue();
        assertEquals(40, attempted);
        assertEquals(attempted, success + failed);
        assertEquals(0.0, ((Number) a.get("exceptions")).doubleValue(), 0.001);

        long p50 = ((Number) a.get("latencyP50Nanos")).longValue();
        long p95 = ((Number) a.get("latencyP95Nanos")).longValue();
        long p99 = ((Number) a.get("latencyP99Nanos")).longValue();
        assertTrue(p50 <= p95 && p95 <= p99);

        long detailAccepted = ((Number) a.get("detailOfferAccepted")).longValue();
        long detailPersisted = ((Number) a.get("detailsPersisted")).longValue();
        // 口径：40×(1+1)=80；限速写后仍可能最终刷完
        assertTrue(detailAccepted <= 80);
        assertNotNull(a.get("detailEnqueueSuccessRate"));
        assertNotNull(a.get("detailPersistSuccessRate"));
        assertEquals(0.0, ((Number) a.get("writeFail")).doubleValue(), 0.001);

        @SuppressWarnings("unchecked")
        Map<String, Object> b = (Map<String, Object>) json.get("trackB");
        assertEquals(false, b.get("enabled"));
        assertEquals(false, b.get("simulated"));
        assertFalse(b.containsKey("simulatedL2Complete"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        String summary = """
                isolation=PASS
                scenario=S6_WRITER_BACKLOG
                runId=%s
                concurrency=4
                maxRequests=40
                modelsPerTrace=1
                toolsPerTrace=1
                detailsPerRequestExpected=2
                writerDelayMs=5
                pauseWriter=false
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
                peakKeepDepth=%s
                peakStaging=%s
                peakRegistry=%s
                queueDroppedSample=%s
                queueDroppedCore=%s
                detailPersistNote=persisted_rows_not_requests; expect_up_to_80
                backlogNote=writerDelayMs_slows_tick; peaks_may_show_transient_depth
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
                a.get("peakKeepDepth"),
                a.get("peakStaging"),
                a.get("peakRegistry"),
                a.get("queueDroppedSample"),
                a.get("queueDroppedCore"),
                saved.toAbsolutePath(),
                docJson,
                ModeMEnvironment.active());
        Files.writeString(MODULE_OUT.resolve("PERF1_S6_SUMMARY.txt"), summary);
        Files.writeString(DOC_DIR.resolve("PERF1_S6_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }
}
