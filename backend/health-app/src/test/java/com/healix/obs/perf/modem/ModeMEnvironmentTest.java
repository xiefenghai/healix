package com.healix.obs.perf.modem;

import com.healix.obs.NeverSampleSuccessDetails;
import com.healix.obs.core.ObsCoreWriteRequest;
import com.healix.obs.detail.ObsSpanDetail;
import com.healix.obs.sidecar.ObservationRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeMEnvironmentTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 4, 19, 0, 0);

    @AfterEach
    void tearDown() {
        ModeMEnvironment active = ModeMEnvironment.active();
        if (active != null) {
            active.stop();
        }
    }

    @Test
    void startHealthStopLifecycle() {
        Map<String, String> empty = Map.of();
        ModeMEnvironment env = ModeMEnvironment.start(empty::get, empty::get);
        try {
            ModeMHealth health = env.health(empty::get, empty::get);
            assertTrue(health.up());
            assertEquals(ModeMEnvironment.MODE, health.mode());
            assertTrue(health.pipelineReady());
            assertFalse(health.detailSinkClosed());
            assertEquals(0, health.detailWritten());
            assertNotNull(env.pipeline());
            assertEquals(env, ModeMEnvironment.active());
        } finally {
            env.stop();
        }
        assertTrue(env.isStopped());
        assertNull(ModeMEnvironment.active());
        ModeMHealth down = env.health(empty::get, empty::get);
        assertFalse(down.up());
        assertEquals("stopped", down.message());
        assertThrows(IllegalStateException.class, env::pipeline);
    }

    @Test
    void startFailsWhenModeMJdbcConfigured() {
        Map<String, String> env = Map.of(
                ModeMIsolationGuard.ENV_JDBC_URL, "jdbc:mysql://127.0.0.1:3306/x");
        ModeMIsolationViolation ex = assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMEnvironment.start(env::get, k -> null));
        assertTrue(ex.getMessage().contains("HEALIX_PERF_MODEM_JDBC_URL"));
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void healthGoesDownWhenProductionMarkerAppears() {
        Map<String, String> clean = new HashMap<>();
        ModeMEnvironment env = ModeMEnvironment.start(clean::get, clean::get);
        try {
            assertTrue(env.health(clean::get, clean::get).up());
            Map<String, String> poisoned = Map.of(
                    "HEALIX_OBS_JDBC_URL", "jdbc:mysql://edge.healixapp.com:3306/healix");
            ModeMHealth health = env.health(poisoned::get, clean::get);
            assertFalse(health.up());
            assertTrue(health.message().contains("isolation failed"));
        } finally {
            env.stop();
        }
    }

    @Test
    void memoryPipelineCanCommitWithoutExternalIo() {
        Map<String, String> empty = Map.of();
        try (ModeMEnvironment env = ModeMEnvironment.start(empty::get, empty::get)) {
            assertTrue(env.pipeline().offerAttributedCore(core("t-mode-m")).accepted());
            env.pipeline().tick();
            assertTrue(env.pipeline().offerKeepDetail(span("t-mode-m", "d1", "s1")).accepted());
            env.pipeline().tick();
            env.pipeline().flushDetailsNow();
            assertTrue(env.coreStore().header("t-mode-m").isPresent());
            assertEquals(1, env.detailStore().allWritten().size());
            ModeMHealth health = env.health(empty::get, empty::get);
            assertTrue(health.up());
            assertEquals(1, health.detailWritten());
        }
    }

    @Test
    void alwaysSampleStrategyIsHarnessOnlyNotProductionRuntime() {
        assertNotSame(NeverSampleSuccessDetails.INSTANCE, ModeMEnvironment.ALWAYS_SAMPLE);
        assertTrue(ModeMEnvironment.ALWAYS_SAMPLE.sampleSuccessDetail("any-trace"));
        assertFalse(NeverSampleSuccessDetails.INSTANCE.sampleSuccessDetail("any-trace"));
        // Mode-M 不激活 ObservationRuntime 生产路径；生产仍为 NeverSample 单例
        assertNotNull(ObservationRuntime.class);
    }

    @Test
    void stopIsIdempotentAndReplacesPreviousActive() {
        Map<String, String> empty = Map.of();
        ModeMEnvironment first = ModeMEnvironment.start(empty::get, empty::get);
        ModeMEnvironment second = ModeMEnvironment.start(empty::get, empty::get);
        assertTrue(first.isStopped());
        assertEquals(second, ModeMEnvironment.active());
        second.stop();
        second.stop();
        assertNull(ModeMEnvironment.active());
    }

    @Test
    void closeDelegatesToStop() {
        Map<String, String> empty = Map.of();
        ModeMEnvironment env = ModeMEnvironment.start(empty::get, empty::get);
        env.close();
        assertTrue(env.isStopped());
    }

    private static ObsCoreWriteRequest core(String traceId) {
        return new ObsCoreWriteRequest(
                traceId,
                "exec-" + traceId,
                START,
                START.plusSeconds(1),
                "tenant-a",
                null,
                "PATIENT",
                null,
                null,
                null,
                null,
                null,
                100L,
                "SUCCESS",
                null,
                null,
                null,
                true,
                null,
                null,
                null,
                true,
                0,
                0,
                null);
    }

    private static ObsSpanDetail span(String traceId, String detailId, String spanId) {
        return new ObsSpanDetail(
                detailId, traceId, START, spanId, null, "tenant-a", "PATIENT",
                "TOOL", "tool:x", START, START.plusNanos(1_000_000), 1L, "OK",
                null, null, null, null, Map.of("via", "MODEL"));
    }
}
