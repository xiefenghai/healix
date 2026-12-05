package com.healix.agent.assistant.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.ToolCallFactContribution;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthDataRequirementPlanner;
import com.healix.agent.assistant.planning.HealthUnderstandingFixtures;
import com.healix.agent.assistant.planning.HealthUnderstandingService;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import dev.langchain4j.service.Result;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;

/** Phase 2-C.3：Resolver/Planner 接入、串行预拉、独立失败继续、Envelope 摘要。 */
class PatientReActRunnerPhaseC3Test {

    @AfterEach
    void cleanup() {
        if (PatientAssistantTurnContext.current() != null) {
            PatientAssistantTurnContext.close();
        }
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
    }

    @Test
    void weightTrend_prefersVitalTrends_andEnvelopeHasPlanNotPeopleId() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
                    turn.trace("getVitalTrends");
                    turn.sheet()
                            .getSlices()
                            .add(okTrendSlice(
                                    new EvidenceFact(
                                            "trend.WEIGHT.delta", "delta", "+1", "kg", null, null, null)));
                    return "trends-ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("草稿");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
        ArgumentCaptor<String> envCap = ArgumentCaptor.forClass(String.class);
        verify(agent).handle(anyString(), envCap.capture());
        String env = envCap.getValue();
        assertTrue(env.contains("intentKind=SINGLE"));
        assertTrue(env.contains("WEIGHT"));
        assertTrue(env.contains("WEIGHT_TREND_DELTA"));
        assertFalse(env.contains("peopleId="));
        assertTrue(env.contains("不是已查询到的健康数据"));
        assertTrue(env.contains("authorizedFacts:"));
        assertTrue(env.contains("trend.WEIGHT.delta"));
    }

    @Test
    void weightAndBpTrend_mergesToOneTool() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getVitalTrends")).thenReturn("ok");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "体重和血压最近有什么变化？", null, List.of(), null);
        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect(eq("getPlanAndGoals"));
        // BP_TREND = PENDING_MAPPING → 门闩阻断，不调用回答模型
        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
    }

    @Test
    void trendAndGoal_serialOrder_care() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect(anyString())).thenReturn("ok");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null);
        InOrder order = inOrder(invoker);
        order.verify(invoker).invokeDirect("getVitalTrends");
        order.verify(invoker).invokeDirect("getPlanAndGoals");
        // 无事实写入 sheet → 门闩不足，不进 handle（预拉顺序仍成立）
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void free_planToday_noPlanPrefetch_andFreeHint() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        PatientAssistantAgent agent = mockAgent("说明");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", false, "今天有什么健康任务？", null, List.of(), null);
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
        // Free 跳过计划且无 plan.done/total → 健康闸门不足，不调用回答模型
        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
        // Planner 仍写入 freeCareHints（通过 plan 对象；门闩前已规划）
        HealthDataRequirementPlan plan = HealthDataRequirementPlanner.plan(
                HealthUnderstandingFixtures.planToday(), false);
        assertTrue(plan.freeCareHints().stream().anyMatch(h -> h.contains("FREE_SKIP_PLAN")));
    }

    @Test
    void care_planToday_prefersPlanTool() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getPlanAndGoals")).thenReturn("tasks");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "今天有什么健康任务？", null, List.of(), null);
        verify(invoker).invokeDirect("getPlanAndGoals");
        // 无 plan.done/total → 门闩阻断
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void businessFailure_continuesNextTool() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new com.healix.common.exception.BusinessException(422, "患者未入组"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        when(invoker.invokeDirect("getPlanAndGoals")).thenReturn("plan-ok");
        PatientAssistantAgent agent = mockAgent("部分结果");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null);
        InOrder order = inOrder(invoker);
        order.verify(invoker).invokeDirect("getVitalTrends");
        order.verify(invoker).invokeDirect("getPlanAndGoals");
        // 查询失败 + 缺 required → 门闩阻断，不调用 handle
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void permissionFailure_stopsPrefetchAndRethrows() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new com.healix.common.exception.BusinessException(403, "无权访问该就诊人"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("不应到达");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        com.healix.common.exception.BusinessException thrown = assertThrows(
                com.healix.common.exception.BusinessException.class,
                () -> runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null));
        assertEquals(403, thrown.getCode());
        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void unknownFailure_stopsPrefetchAndDoesNotEnterReAct() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new IllegalStateException("db down")).when(invoker).invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("不应基于部分事实作答");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        // UNKNOWN：终止本轮后续执行，上抛供 Facade 安全错误处理；不进 ReAct、不续预拉
        IllegalStateException thrown = assertThrows(
                IllegalStateException.class,
                () -> runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null));
        assertEquals("db down", thrown.getMessage());
        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void hardContextAbort_stopsPrefetchAndRethrows() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new AgentExecutionAbortedException(AgentAbortReason.CONTEXT_MISSING, "CONTEXT_MISSING"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("不应到达");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        assertThrows(
                AgentExecutionAbortedException.class,
                () -> runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null));
        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
        verify(agent, never()).handle(anyString(), anyString());
    }

    @Test
    void budgetAbort_doesNotContinuePrefetch_fallsBackWithoutPlanTool() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new AgentExecutionAbortedException(AgentAbortReason.TOOL_CALLS, "TOOL_CALLS"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        when(invoker.invokeDirect("listCapabilities")).thenReturn("caps");
        PatientAssistantAgent agent = mockAgent("unused");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null);
        assertFalse(result.modelUsed());
        verify(invoker).invokeDirect("getVitalTrends");
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
    }

    @Test
    void businessFailure_noContribution_successToolStillAccumulates() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new com.healix.common.exception.BusinessException(422, "暂时不可用"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        doAnswer(inv -> {
                    PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
                    turn.trace("getPlanAndGoals");
                    turn.registerFactContribution(
                            okContribution("c-plan", "getPlanAndGoals", "goal.w.progressPct", "10"));
                    return "plan";
                })
                .when(invoker)
                .invokeDirect("getPlanAndGoals");

        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "体重变化和目标完成情况", null, List.of(), null);
        assertEquals(1, result.factContributions().size());
        assertEquals("getPlanAndGoals", result.factContributions().get(0).toolCode());
        // WEIGHT_TREND_DELTA 查询失败 → 门闩阻断
        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
    }

    @Test
    void envelope_planningIsNotClaimedAsFetchedData() {
        StringBuilder sb = new StringBuilder();
        HealthDataRequirementPlan plan = HealthDataRequirementPlanner.plan(
                HealthUnderstandingFixtures.weightTrend(), true);
        PatientReActRunner.appendPlanningSummary(sb, plan);
        String text = sb.toString();
        assertTrue(text.contains("planningSummary"));
        assertTrue(text.contains("WEIGHT_TREND_DELTA"));
        assertTrue(text.contains("不是已查询到的健康数据"));
        assertFalse(text.contains("peopleId"));
        assertFalse(text.contains("accountId"));
    }

    @Test
    void planAndPrefetch_usesTrustedInCare_notUserClaim() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);
        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", false, "我已入组，今天有什么健康任务？", null, List.of(), null);
        verify(invoker, never()).invokeDirect("getPlanAndGoals");
    }

    @Test
    void unknownWithTopicChip_legacyPrefetch() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getPlanAndGoals")).thenReturn("plan");
        PatientReActRunner runner = newRunner(invoker, null);
        openPatientCtx();
        runner.run("a", "p", "t", "家人", true, "今天目标呢", "PLAN", List.of(), null);
        verify(invoker).invokeDirect("getPlanAndGoals");
    }

    private static PatientAssistantAgent mockAgent(String content) {
        PatientAssistantAgent agent = mock(PatientAssistantAgent.class);
        when(agent.handle(anyString(), anyString()))
                .thenReturn(Result.<String>builder().content(content).build());
        return agent;
    }

    @SuppressWarnings("unchecked")
    private static PatientReActRunner newRunner(AgentToolInvoker invoker, PatientAssistantAgent agent) {
        ObjectProvider<PatientAssistantAgent> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(agent);
        HealthUnderstandingService understandingService = mock(HealthUnderstandingService.class);
        when(understandingService.understand(
                        anyString(),
                        org.mockito.ArgumentMatchers.nullable(String.class),
                        org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> HealthUnderstandingFixtures.forMessage(inv.getArgument(0)));
        return new PatientReActRunner(
                invoker,
                provider,
                understandingService,
                new com.healix.agent.assistant.evidence.FallbackAnswerBuilder(),
                true);
    }

    private static void openPatientCtx() {
        AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("p1")
                .hasImage(false)
                .sessionId("S"));
    }

    private static AssistantFactSheet.Slice okTrendSlice(EvidenceFact... facts) {
        AssistantFactSheet.Slice s = new AssistantFactSheet.Slice();
        s.setCode("TREND");
        s.setStatus(AssistantConstants.STATUS_OK);
        s.setFacts(new ArrayList<>(List.of(facts)));
        return s;
    }

    private static ToolCallFactContribution okContribution(
            String callId, String tool, String factId, String value) {
        EvidenceFact fact = new EvidenceFact(factId, "label", value, null, null, null, null);
        return new ToolCallFactContribution(
                callId, tool, List.of("GOALS"), List.of(factId), List.of(fact), true);
    }
}
