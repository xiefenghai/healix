package com.healix.agent.assistant.react;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.evidence.EvidenceSet;
import com.healix.agent.assistant.evidence.EvidenceSetBuilder;
import com.healix.agent.assistant.evidence.FactIdMappingRules;
import com.healix.agent.assistant.evidence.TurnIdentity;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthDataRequirementPlanner;
import com.healix.agent.assistant.planning.HealthUnderstandingFixtures;
import com.healix.agent.assistant.planning.HealthUnderstandingService;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import dev.langchain4j.service.Result;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

/** S4：PatientReActRunner EvidenceSet 门闩与 authorizedFacts 注入。 */
class PatientReActRunnerEvidenceGateTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 5, 12, 0);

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
    void insufficientRequired_neverCallsHandle() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getVitalTrends")).thenReturn("ok");
        PatientAssistantAgent agent = mockAgent("不应到达");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
        assertTrue(
                result.draft().contains("无法根据已授权")
                        || result.draft().contains("还没有足够")
                        || result.draft().contains("健康记录")
                        || result.draft().contains("个人记录"));
        assertTrue(result.healthFactGateRequired());
        assertFalse(result.modelUsed());
        assertEquals(
                com.healix.agent.assistant.evidence.DraftOrigin.DETERMINISTIC, result.draftOrigin());
    }

    @Test
    void requiredQueryFailure_neverCallsHandle() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doThrow(new com.healix.common.exception.BusinessException(422, "患者未入组"))
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("不应到达");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
    }

    @Test
    void pendingMapping_bpTrend_neverCallsHandle() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    seedTrendFacts(PatientAssistantTurnContext.require().sheet(), true);
                    PatientAssistantTurnContext.require().trace("getVitalTrends");
                    return "ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("不应到达");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "体重和血压最近有什么变化？", null, List.of(), null);

        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
    }

    @Test
    void sufficient_callsHandle_andEnvelopeHasAuthorizedNumbers() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    seedTrendFacts(PatientAssistantTurnContext.require().sheet(), false);
                    PatientAssistantTurnContext.require().trace("getVitalTrends");
                    return "ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("体重略有上升");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        ArgumentCaptor<String> envCap = ArgumentCaptor.forClass(String.class);
        verify(agent, times(1)).handle(anyString(), envCap.capture());
        assertTrue(result.modelUsed());
        String env = envCap.getValue();
        assertTrue(env.contains("authorizedFacts:"));
        assertTrue(env.contains("factId=" + FactIdMappingRules.FID_WEIGHT_DELTA));
        assertTrue(env.contains("value=+1.2"));
        assertTrue(env.contains("unit=kg"));
        assertTrue(env.contains("metric=WEIGHT") || env.contains("metric=weight") || env.contains("metric="));
        assertTrue(env.contains("factSemantic="));
        assertTrue(env.contains("direction="));
        assertTrue(env.contains("status=" + AssistantConstants.STATUS_OK));
    }

    @Test
    void envelope_excludesUnauthorizedBmiAndInsight() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    AssistantFactSheet sheet = PatientAssistantTurnContext.require().sheet();
                    seedTrendFacts(sheet, false);
                    addFact(sheet, "TREND", "trend.BMI.delta", "0.3", null);
                    addFact(sheet, "INSIGHT", "insight.weight.summary", "体重偏高", null);
                    PatientAssistantTurnContext.require().trace("getVitalTrends");
                    return "ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        ArgumentCaptor<String> envCap = ArgumentCaptor.forClass(String.class);
        verify(agent).handle(anyString(), envCap.capture());
        String env = envCap.getValue();
        assertTrue(env.contains("authorizedFacts:"));
        assertFalse(env.contains("trend.BMI.delta"));
        assertFalse(env.contains("insight.weight.summary"));
        assertFalse(env.contains("体重偏高"));
        // 授权块内不得出现未授权 BMI 值；planning 可含 topic 名
        int authIdx = env.indexOf("authorizedFacts:");
        int noteIdx = env.indexOf("- note=以上为当前问题授权数字事实", authIdx);
        String authBlock = env.substring(authIdx, noteIdx > authIdx ? noteIdx : env.length());
        assertFalse(authBlock.contains("BMI"));
        assertFalse(authBlock.contains("0.3"));
    }

    @Test
    void envelope_planningSummary_andAuthorizedFacts_areSeparateSections() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    seedTrendFacts(PatientAssistantTurnContext.require().sheet(), false);
                    PatientAssistantTurnContext.require().trace("getVitalTrends");
                    return "ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        ArgumentCaptor<String> envCap = ArgumentCaptor.forClass(String.class);
        verify(agent).handle(anyString(), envCap.capture());
        String env = envCap.getValue();
        assertTrue(env.contains("planningSummary:"));
        assertTrue(env.contains("authorizedFacts:"));
        int planIdx = env.indexOf("planningSummary:");
        int authIdx = env.indexOf("authorizedFacts:");
        assertTrue(planIdx >= 0 && authIdx > planIdx);
        assertTrue(env.contains("不是已查询到的健康数据"));
    }

    @Test
    void optionalMissing_requiredOk_allowsHandle() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        doAnswer(inv -> {
                    // 仅 delta（required），缺 optional latest
                    addFact(
                            PatientAssistantTurnContext.require().sheet(),
                            "TREND",
                            FactIdMappingRules.FID_WEIGHT_DELTA,
                            "-0.5",
                            "kg");
                    PatientAssistantTurnContext.require().trace("getVitalTrends");
                    return "ok";
                })
                .when(invoker)
                .invokeDirect("getVitalTrends");
        PatientAssistantAgent agent = mockAgent("ok");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(agent, times(1)).handle(anyString(), anyString());
        assertTrue(result.modelUsed());
    }

    @Test
    void capabilities_noHealthGate_keepsCallingHandle() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("listCapabilities")).thenAnswer(inv -> {
            PatientAssistantTurnContext.require().trace("listCapabilities");
            return "caps";
        });
        PatientAssistantAgent agent = mockAgent("我可以帮你查看记录");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "你能帮我做什么", null, List.of(), null);

        verify(agent, times(1)).handle(anyString(), anyString());
        assertTrue(result.modelUsed());
        ArgumentCaptor<String> envCap = ArgumentCaptor.forClass(String.class);
        verify(agent).handle(anyString(), envCap.capture());
        // 无健康闸门时不应强制注入授权数字块
        assertFalse(envCap.getValue().contains("authorizedFacts:"));
    }

    @Test
    void identityMismatch_refusesAttach_andEnvelopeSkipsInject() {
        openPatientCtx();
        PatientAssistantTurnContext.open("acc", "p1", "t", "家人", true, null, null);
        try {
            HealthDataRequirementPlan plan =
                    HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightTrend(), true);
            PatientAssistantTurnContext.require().setRequirementPlan(plan);
            seedTrendFacts(PatientAssistantTurnContext.require().sheet(), false);

            String execId = AgentExecutionContext.require().executionId();
            TurnIdentity wrong = new TurnIdentity("acc", "OTHER", "t", execId);
            EvidenceSet foreign = EvidenceSetBuilder.build(
                    plan, PatientAssistantTurnContext.require().sheet(), wrong, true, List.of());
            assertTrue(foreign.sufficientForAnswer());
            assertFalse(foreign.matchesTurn(PatientAssistantTurnContext.require().turnIdentity()));
            assertFalse(PatientAssistantTurnContext.require().attachEvidenceSet(foreign));
            assertNull(PatientAssistantTurnContext.require().evidenceSet());

            String env = PatientReActRunner.buildEnvelope(
                    PatientAssistantTurnContext.require(), "最近体重有什么变化？", List.of());
            assertFalse(env.contains("authorizedFacts:"));
            assertTrue(env.contains("planningSummary:"));
        } finally {
            PatientAssistantTurnContext.close();
        }
    }

    @Test
    void incompleteTurnIdentity_healthGate_blocksHandle() {
        // 无 AgentExecutionContext → executionId 空 → fail closed
        PatientAssistantTurnContext.open("acc", "p1", "t", "家人", true, null, null);
        try {
            HealthDataRequirementPlan plan =
                    HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightTrend(), true);
            PatientAssistantTurnContext.require().setRequirementPlan(plan);
            seedTrendFacts(PatientAssistantTurnContext.require().sheet(), false);
            assertFalse(PatientAssistantTurnContext.require().turnIdentity().isComplete());

            PatientReActRunner runner = newRunner(mock(AgentToolInvoker.class), mockAgent("x"));
            assertFalse(runner.mountEvidenceAndAllowHandle(
                    PatientAssistantTurnContext.require(), List.of()));
        } finally {
            PatientAssistantTurnContext.close();
        }
    }

    @Test
    void fallbackPath_doesNotCallAnswerModelAgain() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("getVitalTrends")).thenReturn("ok");
        // 无事实 → 门闩阻断 → degradeWithoutModel；不应调用 handle
        PatientAssistantAgent agent = mockAgent("模型回答");
        PatientReActRunner runner = newRunner(invoker, agent);

        openPatientCtx();
        PatientReActRunner.RunResult result =
                runner.run("acc", "p1", "t", "家人", true, "最近体重有什么变化？", null, List.of(), null);

        verify(agent, never()).handle(anyString(), anyString());
        assertFalse(result.modelUsed());
        verify(invoker, never()).invokeDirect(eq("listCapabilities"));
    }

    // ---- helpers ----

    private static void seedTrendFacts(AssistantFactSheet sheet, boolean withBmiLeak) {
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_DELTA, "+1.2", "kg");
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71.5", "kg");
        if (withBmiLeak) {
            addFact(sheet, "TREND", "trend.BMI.delta", "0.2", null);
        }
    }

    private static void addFact(AssistantFactSheet sheet, String sliceCode, String factId, String value, String unit) {
        AssistantFactSheet.Slice slice =
                sheet.getSlices().stream()
                        .filter(x -> sliceCode.equals(x.getCode()))
                        .findFirst()
                        .orElseGet(() -> {
                            AssistantFactSheet.Slice n = new AssistantFactSheet.Slice();
                            n.setCode(sliceCode);
                            n.setStatus(AssistantConstants.STATUS_OK);
                            n.setAsOf(T0);
                            sheet.getSlices().add(n);
                            return n;
                        });
        slice.getFacts().add(new EvidenceFact(factId, factId, value, unit, T0, "vital_record", "src1"));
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
                .sessionId("S-s4"));
    }
}
