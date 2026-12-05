package com.healix.obs.perf.driver;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerfDriverConfigTest {

    @TempDir
    Path temp;

    @Test
    void presetS1Valid() {
        PerfDriverConfig cfg = PerfDriverConfig.preset(PerfScenario.S1_NORMAL).outputDir(temp).build();
        assertEquals(PerfScenario.S1_NORMAL, cfg.scenario());
        assertTrue(cfg.maxRequests() > 0 || cfg.durationMs() > 0);
    }

    @Test
    void rejectsMissingStopCondition() {
        assertThrows(IllegalArgumentException.class, () -> PerfDriverConfig.builder()
                .scenario(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .durationMs(0)
                .maxRequests(0)
                .outputDir(temp)
                .build());
    }

    @Test
    void rejectsConcurrencyAboveSafetyValve() {
        assertThrows(IllegalArgumentException.class, () -> PerfDriverConfig.builder()
                .scenario(PerfScenario.S2_PEAK)
                .concurrency(PerfDriverConfig.SAFETY_MAX_CONCURRENCY + 1)
                .maxRequests(10)
                .outputDir(temp)
                .build());
    }

    @Test
    void rejectsBurstWithoutWindow() {
        assertThrows(IllegalArgumentException.class, () -> PerfDriverConfig.builder()
                .scenario(PerfScenario.S3_BURST)
                .concurrency(1)
                .maxRequests(5)
                .burstMultiplier(3.0)
                .burstWindowMs(0)
                .outputDir(temp)
                .build());
    }

    @Test
    void rejectsDurationAboveSafetyValve() {
        assertThrows(IllegalArgumentException.class, () -> PerfDriverConfig.builder()
                .scenario(PerfScenario.S1_NORMAL)
                .concurrency(1)
                .durationMs(PerfDriverConfig.SAFETY_MAX_DURATION_MS + 1)
                .maxRequests(0)
                .outputDir(temp)
                .build());
    }

    @Test
    void allPresetsBuild() {
        for (PerfScenario s : PerfScenario.values()) {
            assertDoesNotThrow(() -> PerfDriverConfig.preset(s).outputDir(temp).build(), s.name());
        }
    }
}
