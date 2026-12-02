package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentToolPolicy;
import com.healix.agent.harness.AgentToolRegistry;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.support.AiUsageGuard;
import com.healix.core.assistant.domain.AiMessage;
import com.healix.core.assistant.domain.AiSession;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.dto.MessageDto;
import com.healix.core.assistant.dto.PreparedTurn;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.service.AssistantAccessGuard;
import com.healix.core.assistant.service.AssistantConsentService;
import com.healix.core.assistant.service.AssistantConversationService;
import com.healix.core.assistant.service.CareServiceEntryService;
import com.healix.core.assistant.service.InsightQueryService;
import com.healix.core.assistant.service.InsightRuleService;
import com.healix.core.assistant.service.TrendSummaryService;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.identity.service.IdentityService;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * AD-FACT-01 Round 2：Facade B3 闸门 —— 不匹配时证明未调用 {@link GroundingFallbackFacts#build}。
 */
@ExtendWith(MockitoExtension.class)
class AssistantPhaseB3RequirementGateTest {

    @Mock
    private AssistantAccessGuard accessGuard;
    @Mock
    private AssistantConsentService consentService;
    @Mock
    private AssistantConversationService conversationService;
    @Mock
    private InsightRuleService insightRuleService;
    @Mock
    private InsightQueryService insightQueryService;
    @Mock
    private TrendSummaryService trendSummaryService;
    @Mock
    private CareServiceEntryService careServiceEntryService;
    @Mock
    private IdentityService identityService;
    @Mock
    private AssistantPromptComposer promptComposer;
    @Mock
    private AssistantInputGuard inputGuard;
    @Mock
    private AssistantReplyGuard replyGuard;
    @Mock
    private PatientAssistantDailyCap dailyCap;
    @Mock
    private LlmClient llmClient;
    @Mock
    private AiUsageGuard aiUsageGuard;
    @Mock
    private PatientReActRunner patientReActRunner;

    private PatientAssistantFacade facade;

    @BeforeEach
    void setUp() {
        AgentHarnessProperties harness = new AgentHarnessProperties();
        facade = new PatientAssistantFacade(
                accessGuard,
                consentService,
                conversationService,
                insightRuleService,
                insightQueryService,
                trendSummaryService,
                careServiceEntryService,
                identityService,
                promptComposer,
                inputGuard,
                replyGuard,
                dailyCap,
                llmClient,
                aiUsageGuard,
                patientReActRunner,
                new AgentToolPolicy(new AgentToolRegistry(harness), harness),
                harness);
        ReflectionTestUtils.setField(facade, "patientEnabled", true);
        when(promptComposer.getPromptVersion()).thenReturn("t");
        GroundingFallbackFacts.enableBuildCallProbeForTest();
    }

    @AfterEach
    void cleanup() {
        GroundingFallbackFacts.clearBuildCallProbeForTest();
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
        MDC.clear();
    }

    @Test
    void match_callsBuild_andFallback() {
        EvidenceFact cat = new EvidenceFact("goal.G1.category", "目标类目", "WEIGHT", null, null, null, null);
        EvidenceFact pct = new EvidenceFact("goal.G1.progressPct", "进度", "40", null, null, null, null);
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1",
                "getPlanAndGoals",
                List.of("GOALS"),
                List.of(cat.factId(), pct.factId()),
                List.of(cat, pct),
                true);
        String userMsg = "减重目标完成多少了";
        stubSendPath(userMsg, "编造进度 99%", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造进度 99%"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(
                        any(),
                        any(),
                        org.mockito.ArgumentMatchers.argThat(t -> t != null && t.contains("40")),
                        any()))
                .thenAnswer(inv -> new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK, inv.getArgument(2), AssistantConstants.SAFETY_NONE));

        stubFinishCompleted();

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        assertEquals(1, GroundingFallbackFacts.buildCallCountForTest());
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_FALLBACK, a.getSafetyAction());
                    assertTrue(a.getFinalReply().contains("40"));
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "replace".equals(e.get("event"))));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void mismatch_skipsBuild_returnsP13() {
        EvidenceFact rem = new EvidenceFact("goal.G1.remaining", "还差", "5", null, null, null, null);
        EvidenceFact cat = new EvidenceFact("goal.G1.category", "目标类目", "WEIGHT", null, null, null, null);
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1",
                "getPlanAndGoals",
                List.of("GOALS"),
                List.of(cat.factId(), rem.factId()),
                List.of(cat, rem),
                true);
        String userMsg = "减重目标完成多少了"; // GOAL_PROGRESS；贡献仅 remaining → 无法证明
        stubSendPath(userMsg, "编造 55%", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造 55%"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));

        stubFinishP13();

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        assertEquals(0, GroundingFallbackFacts.buildCallCountForTest());
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_SAFE_REPLY, a.getSafetyAction());
                    assertEquals(AssistantConstants.P13_SAFE_REPLY, a.getFinalReply());
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void unknownRequirement_skipsBuild_evenWithWeightTheme() {
        EvidenceFact w = new EvidenceFact("trend.WEIGHT.latest", "体重", "70", "kg", null, null, null);
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(w.factId()),
                List.of(w),
                true);
        String userMsg = "体重怎么样"; // UNKNOWN
        stubSendPath(userMsg, "编造 999", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造 999"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));

        stubFinishP13();

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        assertEquals(0, GroundingFallbackFacts.buildCallCountForTest());
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.P13_SAFE_REPLY, a.getFinalReply());
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_SAFE_REPLY, a.getSafetyAction());
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void requiredFieldTruncated_skipsBuild_returnsP13() {
        // progressPct 正式排序第 7，截断后不在最终集合 → 闸门拒 → 不调用 build
        List<EvidenceFact> many = new ArrayList<>();
        many.add(new EvidenceFact("goal.G1.category", "目标类目", "WEIGHT", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.progressPct", "进度", "40", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.name", "名称", "减重", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.baseline", "基线", "80", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.target", "目标", "70", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.unit", "单位", "kg", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.goalType", "类型", "OUTCOME", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.display", "展示", "减重目标", null, null, null, null));
        many.add(new EvidenceFact("goal.G1.direction", "方向", "DOWN", null, null, null, null));
        List<String> ids = many.stream().map(EvidenceFact::factId).toList();
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1", "getPlanAndGoals", List.of("GOALS"), ids, many, true);

        assertFalse(
                GroundingFallbackFacts.collectFinalFacts(List.of(contrib), "减重目标完成多少了", null).stream()
                        .anyMatch(f -> "goal.G1.progressPct".equals(f.factId())));

        String userMsg = "减重目标完成多少了";
        stubSendPath(userMsg, "编造 77%", List.of(contrib));
        when(replyGuard.validate(any(), any(), eq("编造 77%"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));
        stubFinishP13();

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        assertEquals(0, GroundingFallbackFacts.buildCallCountForTest());
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.P13_SAFE_REPLY, a.getFinalReply());
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_SAFE_REPLY, a.getSafetyAction());
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void missingRequiredField_skipsBuild_returnsP13() {
        EvidenceFact latest = new EvidenceFact("trend.WEIGHT.latest", "体重", "70", "kg", null, null, null);
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(latest.factId()),
                List.of(latest),
                true);
        String userMsg = "减重目标完成多少了"; // GOAL_PROGRESS；仅 latest → 缺失
        stubSendPath(userMsg, "编造 12%", List.of(contrib));
        when(replyGuard.validate(any(), any(), eq("编造 12%"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));
        stubFinishP13();

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        assertEquals(0, GroundingFallbackFacts.buildCallCountForTest());
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.P13_SAFE_REPLY, a.getFinalReply());
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_SAFE_REPLY, a.getSafetyAction());
                    return true;
                }));
    }

    private void stubFinishCompleted() {
        AiMessage finished = new AiMessage();
        finished.setId("a1");
        finished.setContent("x");
        when(conversationService.finishAssistant(
                        anyString(),
                        eq(AiMessageStatusEnum.COMPLETED),
                        anyString(),
                        any(),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class)))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a1", "ASSISTANT", "COMPLETED", "x", "STATUS", null, null, List.of()));
    }

    private void stubFinishP13() {
        AiMessage finished = new AiMessage();
        finished.setId("a1");
        when(conversationService.finishAssistant(
                        anyString(),
                        eq(AiMessageStatusEnum.COMPLETED),
                        eq(AssistantConstants.P13_SAFE_REPLY),
                        any(),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class)))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto(
                        "a1",
                        "ASSISTANT",
                        "COMPLETED",
                        AssistantConstants.P13_SAFE_REPLY,
                        "STATUS",
                        null,
                        null,
                        List.of()));
    }

    private void stubSendPath(String userMsg, String draft, List<ToolCallFactContribution> contribs) {
        when(consentService.hasConsented("a", "p")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("S");
        when(conversationService.requireOwnedSession("a", "p", "S")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage assistant = new AiMessage();
        assistant.setId("a1");
        when(conversationService.prepareTurn(session, userMsg, "c1"))
                .thenReturn(new PreparedTurn(session, user, assistant, false));
        when(accessGuard.isInCare("p")).thenReturn(false);
        when(inputGuard.check(userMsg))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));
        when(conversationService.recentTurns("S", "u1", 3)).thenReturn(List.of());
        when(patientReActRunner.plannerReady()).thenReturn(false);
        when(llmClient.isEnabled()).thenReturn(false);

        AssistantFactSheet sheet = new AssistantFactSheet();
        when(patientReActRunner.run(
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        anyBoolean(),
                        anyString(),
                        nullable(String.class),
                        any(),
                        any()))
                .thenReturn(new PatientReActRunner.RunResult(
                        draft,
                        sheet,
                        false,
                        List.of("getPlanAndGoals"),
                        AssistantIntentEnum.STATUS,
                        List.of(),
                        contribs));
    }

    private static AssistantSendCommand command(String content) {
        return new AssistantSendCommand("a", "p", "t", "S", content, "c1", null);
    }
}
