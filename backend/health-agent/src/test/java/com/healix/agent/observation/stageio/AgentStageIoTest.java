package com.healix.agent.observation.stageio;

import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentStageIoTest {

    @AfterEach
    void tearDown() {
        AgentStageIo.setSink(null);
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.OFF);
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.close(null, null);
        }
    }

    @Test
    void off_doesNotEmit() {
        List<AgentStageIoRecord> seen = new ArrayList<>();
        AgentStageIo.setSink(seen::add);
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.OFF);
        openCtx();
        AgentStageIo.pinLevelForCurrentTrace();
        AgentStageIo.record(
                AgentStage.INPUT,
                Map.of("x", 1),
                Map.of("y", 2),
                StageIoStatus.OK,
                null,
                System.currentTimeMillis(),
                null,
                Map.of());
        assertTrue(seen.isEmpty());
    }

    @Test
    void metadata_stripsPayloadBody() {
        List<AgentStageIoRecord> seen = new ArrayList<>();
        AgentStageIo.setSink(seen::add);
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.METADATA);
        openCtx();
        AgentStageIo.pinLevelForCurrentTrace();
        AgentStageIo.record(
                AgentStage.PLANNER,
                Map.of("userMessage", "体重多少"),
                Map.of("plan", "x"),
                StageIoStatus.OK,
                null,
                System.currentTimeMillis(),
                null,
                Map.of());
        assertEquals(1, seen.size());
        assertEquals("NOT_CAPTURED", seen.get(0).captureStatus());
        assertEquals("STRIPPED", seen.get(0).redactionStatus());
    }

    @Test
    void redacted_keepsPayload_andPinsLevelAcrossSwitch() {
        AtomicReference<IoCaptureLevel> level = new AtomicReference<>(IoCaptureLevel.REDACTED_DETAIL);
        List<AgentStageIoRecord> seen = new ArrayList<>();
        AgentStageIo.setSink(seen::add);
        AgentStageIo.setLevelSupplier(level::get);
        openCtx();
        AgentStageIo.pinLevelForCurrentTrace();
        level.set(IoCaptureLevel.OFF); // 钉扎后切换不影响本 Trace
        AgentStageIo.record(
                AgentStage.OUTPUT,
                Map.of("channel", "SYNC"),
                Map.of("finalUserVisibleText", "89 kg"),
                StageIoStatus.OK,
                null,
                System.currentTimeMillis(),
                null,
                Map.of());
        assertEquals(1, seen.size());
        assertEquals(AgentStage.OUTPUT, seen.get(0).stage());
        assertEquals("REDACTED", seen.get(0).redactionStatus());
        assertNotNull(seen.get(0).attributes().get("traceStartMs"));
        assertFalse(seen.get(0).attributes().isEmpty());
    }

    @Test
    void captureFailure_neverThrows_whenSinkExplodes() {
        AgentStageIo.setSink(r -> {
            throw new RuntimeException("boom");
        });
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.FULL_DETAIL);
        openCtx();
        AgentStageIo.pinLevelForCurrentTrace();
        AgentStageIo.record(
                AgentStage.GUARD,
                Map.of(),
                Map.of(),
                StageIoStatus.OK,
                "OK",
                System.currentTimeMillis(),
                null,
                Map.of());
    }

    private static void openCtx() {
        AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType("PATIENT")
                .budget(AgentExecutionBudget.forPatient(false))
                .tenantId("T1")
                .accountId("A1")
                .peopleId("P1")
                .sessionId("S1")
                .startedAtMs(System.currentTimeMillis()));
    }
}
