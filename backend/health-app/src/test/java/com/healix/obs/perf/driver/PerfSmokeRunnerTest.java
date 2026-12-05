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
 * Phase 3-B.0-PERF-1-SMOKE：Mode-M 最低负载冒烟（并发1 / 请求10 / 无突发 / 仅 A 轨）。
 *
 * <p>非正式 S1～S7 压测；不连外部资源；不冻容量。
 */
class PerfSmokeRunnerTest {

    /** 相对 health-app 模块目录 → 仓库 docs。 */
    static final Path DOC_SMOKE_DIR =
            Path.of("..", "..", "docs", "observability", "smoke").toAbsolutePath().normalize();

    static final Path MODULE_OUT = Path.of("target", "perf-smoke-results");

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
        assertNull(ModeMEnvironment.active(), "Mode-M must not remain active after smoke");
    }

    @Test
    void modeMSmokeLowestLoadTrackAOnly() throws Exception {
        // 1) 隔离 Guard：失败立即停止
        try {
            ModeMIsolationGuard.assertIsolated(k -> null, k -> null);
        } catch (ModeMIsolationViolation ex) {
            fail("isolation guard failed, abort smoke: " + ex.getMessage());
        }

        Files.createDirectories(MODULE_OUT);
        Files.createDirectories(DOC_SMOKE_DIR);

        // 2) 最低负载：并发 1、总请求 10、无突发、仅 A 轨
        PerfDriverConfig cfg = PerfDriverConfig.builder()
                .scenario(PerfScenario.S1_NORMAL) // 枚举占位；参数覆盖为 smoke，非正式场景矩阵执行
                .concurrency(1)
                .maxRequests(10)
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

        assertEquals(1, cfg.concurrency());
        assertEquals(10, cfg.maxRequests());
        assertEquals(1.0, cfg.burstMultiplier());
        assertFalse(cfg.trackB());

        PerfLoadDriver driver = new PerfLoadDriver();
        PerfRunResult result = driver.run(cfg, k -> null, k -> null);

        assertNull(ModeMEnvironment.active());
        assertEquals(10, result.trackA().requestsAttempted.get());

        Path saved = new PerfRunResultStore().save(result);
        assertTrue(Files.isRegularFile(saved));
        Map<String, Object> json = new PerfRunResultStore().load(saved);

        Path docJson = DOC_SMOKE_DIR.resolve("PERF1_SMOKE_LAST_RESULT.json");
        Files.copy(saved, docJson, StandardCopyOption.REPLACE_EXISTING);

        assertNotNull(json.get("runId"));
        assertFalse(String.valueOf(json.get("runId")).isBlank());
        assertEquals("M", json.get("mode"));
        assertEquals(false, json.get("capacityFrozen"));
        assertEquals(false, json.get("successDetailCollectionProduction"));

        @SuppressWarnings("unchecked")
        Map<String, Object> trackA = (Map<String, Object>) json.get("trackA");
        assertNotNull(trackA);
        assertEquals("A", trackA.get("track"));
        assertEquals("REAL_MODE_M_PIPELINE", trackA.get("source"));
        assertEquals(10.0, ((Number) trackA.get("requestsAttempted")).doubleValue(), 0.001);
        assertNotNull(trackA.get("requestSuccess"));
        assertNotNull(trackA.get("requestFailed"));
        assertNotNull(trackA.get("latencyP50Nanos"));
        assertNotNull(trackA.get("latencyP95Nanos"));
        assertNotNull(trackA.get("latencyP99Nanos"));
        assertEquals(0.0, ((Number) trackA.get("exceptions")).doubleValue(), 0.001);

        long success = ((Number) trackA.get("requestSuccess")).longValue();
        long failed = ((Number) trackA.get("requestFailed")).longValue();
        assertEquals(10, success + failed);

        @SuppressWarnings("unchecked")
        Map<String, Object> trackB = (Map<String, Object>) json.get("trackB");
        assertNotNull(trackB);
        assertEquals("B", trackB.get("track"));
        assertEquals(false, trackB.get("enabled"));
        assertEquals(false, trackB.get("simulated"));
        assertFalse(trackB.containsKey("simulatedL2Complete"));
        assertFalse(trackB.containsKey("simulatedL2CompleteRate"));
        assertFalse(json.containsKey("combinedSuccessRate"));

        assertTrue(((Number) json.get("throughputRps")).doubleValue() >= 0);

        String summary = """
                isolation=PASS
                runId=%s
                concurrency=1
                maxRequests=10
                burstMultiplier=1.0
                trackB=false
                requestsAttempted=%s
                requestSuccess=%s
                requestFailed=%s
                throughputRps=%s
                latencyP50Nanos=%s
                latencyP95Nanos=%s
                latencyP99Nanos=%s
                exceptions=%s
                jsonModule=%s
                jsonDoc=%s
                modeMActiveAfter=%s
                """.formatted(
                json.get("runId"),
                trackA.get("requestsAttempted"),
                trackA.get("requestSuccess"),
                trackA.get("requestFailed"),
                json.get("throughputRps"),
                trackA.get("latencyP50Nanos"),
                trackA.get("latencyP95Nanos"),
                trackA.get("latencyP99Nanos"),
                trackA.get("exceptions"),
                saved.toAbsolutePath(),
                docJson,
                ModeMEnvironment.active());
        Files.writeString(MODULE_OUT.resolve("PERF1_SMOKE_SUMMARY.txt"), summary);
        Files.writeString(DOC_SMOKE_DIR.resolve("PERF1_SMOKE_SUMMARY.txt"), summary);

        assertNull(ModeMEnvironment.active());
    }
}
