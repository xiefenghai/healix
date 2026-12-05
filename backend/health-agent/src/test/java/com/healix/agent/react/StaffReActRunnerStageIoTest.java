package com.healix.agent.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.agent.observation.stageio.AgentStage;
import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.AgentStageIoRecord;
import com.healix.agent.observation.stageio.IoCaptureLevel;
import com.healix.agent.observation.stageio.StageIoStatus;
import com.healix.core.agent.enums.AgentTypeEnum;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** CARE_COPILOT Stage I/O：强制工具 / Planner / 中断路径节点采集。 */
class StaffReActRunnerStageIoTest {

    private final List<AgentStageIoRecord> seen = new ArrayList<>();

    @AfterEach
    void tearDown() {
        AgentStageIo.setSink(null);
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.OFF);
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
        seen.clear();
    }

    @Test
    void forcedGeneralChat_emitsPlannerPrefetchGuard() {
        enableCapture();
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("answerGeneralChat")).thenReturn("我已经帮你更新了患者档案。");
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        AgentExecutionContext ctx = openStaff();
        ctx.replaceAllowedTools(Set.of("answerGeneralChat"), Set.of("answerGeneralChat"));
        AgentStageIo.pinLevelForCurrentTrace();

        AgentResponse response = runner.run(
                cmd("改一下"),
                "sess",
                List.of(),
                "患者",
                null,
                AgentCapability.GENERAL_CHAT);

        assertEquals(AgentErrors.ACTION_CLAIM_REWRITE, response.reply());
        assertEquals(
                List.of(AgentStage.PLANNER, AgentStage.PREFETCH, AgentStage.GUARD),
                seen.stream().map(AgentStageIoRecord::stage).toList());
        assertEquals("FORCED_GENERAL_CHAT", seen.get(0).reasonCode());
        assertEquals(StageIoStatus.OK, seen.get(1).status());
        assertEquals(StageIoStatus.OK, seen.get(2).status());
        @SuppressWarnings("unchecked")
        Map<String, Object> guardOut = (Map<String, Object>) seen.get(2).outputPayload();
        assertTrue(Boolean.TRUE.equals(guardOut.get("changed")));
        ctx.closeCompleted();
        AgentStageIo.clearPin(ctx.traceId());
    }

    @Test
    void softPlanner_emitsModelInputOutputAndGuard() {
        enableCapture();
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        StaffCockpitAgent agent = mock(StaffCockpitAgent.class);
        when(agent.handle(anyString(), anyString()))
                .thenReturn(dev.langchain4j.service.Result.<String>builder()
                        .content("可以先核对接诊记录。")
                        .build());
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        ReflectionTestUtils.setField(runner, "staffCockpitAgent", agent);
        AgentExecutionContext ctx = openStaff();
        AgentStageIo.pinLevelForCurrentTrace();

        AgentResponse response = runner.run(cmd("看看今天"), "sess", List.of(), "患者", null, null);

        assertEquals("可以先核对接诊记录。", response.reply());
        assertEquals(
                List.of(
                        AgentStage.PLANNER,
                        AgentStage.MODEL_INPUT,
                        AgentStage.MODEL_OUTPUT,
                        AgentStage.GUARD),
                seen.stream().map(AgentStageIoRecord::stage).toList());
        assertEquals("SOFT_REACT_PLANNER", seen.get(0).reasonCode());
        @SuppressWarnings("unchecked")
        Map<String, Object> modelIn = (Map<String, Object>) seen.get(1).inputPayload();
        assertTrue(String.valueOf(modelIn.get("envelope")).contains("看看今天"));
        assertEquals("MODEL", seen.get(2).reasonCode());
        ctx.closeCompleted();
        AgentStageIo.clearPin(ctx.traceId());
    }

    @Test
    void directBudgetAbort_emitsPrefetchBlocked() {
        enableCapture();
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("createArchiveDraft"))
                .thenThrow(new AgentExecutionAbortedException(AgentAbortReason.TOOL_CALLS, "TOOL_CALLS"));
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        AgentExecutionContext ctx = openStaff();
        AgentStageIo.pinLevelForCurrentTrace();

        AgentResponse response = runner.run(
                cmd("继续"),
                "sess",
                List.of(),
                "患者",
                null,
                AgentCapability.CREATE_ARCHIVE);

        assertEquals(AgentErrors.STAFF_ABORT_GENERIC, response.reply());
        assertEquals(AgentStage.PLANNER, seen.get(0).stage());
        assertEquals(AgentStage.PREFETCH, seen.get(1).stage());
        assertEquals(StageIoStatus.BLOCKED, seen.get(1).status());
        assertEquals("TOOL_CALLS", seen.get(1).reasonCode());
        ctx.closeCompleted();
        AgentStageIo.clearPin(ctx.traceId());
    }

    private void enableCapture() {
        AgentStageIo.setSink(seen::add);
        AgentStageIo.setLevelSupplier(() -> IoCaptureLevel.FULL_DETAIL);
    }

    private static AgentChatCommand cmd(String message) {
        return new AgentChatCommand("t", "o", "s", "p", "sess", message, null, null, null, List.of());
    }

    private static AgentExecutionContext openStaff() {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 100_000L, 6, 4, 12, false))
                .peopleId("p1")
                .sessionId("S")
                .tenantId("t")
                .startedAtMs(System.currentTimeMillis()));
    }
}
