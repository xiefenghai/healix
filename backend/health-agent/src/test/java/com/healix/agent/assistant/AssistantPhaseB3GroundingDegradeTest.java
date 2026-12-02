package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

@ExtendWith(MockitoExtension.class)
class AssistantPhaseB3GroundingDegradeTest {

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
    }

    @AfterEach
    void cleanup() {
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
        MDC.clear();
    }

    @Test
    void groundingFail_withRelevantFacts_completesFallback() {
        // Round2：须 Requirement 可证明匹配；GOAL_PROGRESS + WEIGHT theme + progressPct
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
        stubSendPath(userMsg, "编造进度 999%", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造进度 999%"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(
                        any(),
                        any(),
                        org.mockito.ArgumentMatchers.argThat(t -> t != null && t.contains("40")),
                        any()))
                .thenAnswer(inv -> new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK, inv.getArgument(2), AssistantConstants.SAFETY_NONE));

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

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_FALLBACK, a.getSafetyAction());
                    assertTrue(a.getFinalReply().contains("40"));
                    assertEquals("编造进度 999%", a.getDraftReply());
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "replace".equals(e.get("event"))));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void groundingFail_factsFailSecondGuard_thenP13() {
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
        stubSendPath(userMsg, "编造 555", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造 555"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        // 事实说明二次 Guard 失败
        when(replyGuard.validate(
                        any(),
                        any(),
                        org.mockito.ArgumentMatchers.argThat(t -> t != null && t.contains("40")),
                        any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));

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

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command(userMsg), events::add);

        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(a -> {
                    assertEquals(AssistantConstants.SAFETY_GROUNDING_SAFE_REPLY, a.getSafetyAction());
                    assertEquals(AssistantConstants.P13_SAFE_REPLY, a.getFinalReply());
                    assertEquals("编造 555", a.getDraftReply());
                    return true;
                }));
        assertTrue(events.stream().anyMatch(e -> "done".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "error".equals(e.get("event"))));
    }

    @Test
    void groundingFail_noRelevantFacts_p13SafeReply() {
        // Theme=WEIGHT 但贡献仅睡眠 → 无法证明；且问句 UNKNOWN 也会闸门跳过
        EvidenceFact sleep = new EvidenceFact("trend.SLEEP.latest", "睡眠", "7", null, null, null, null);
        ToolCallFactContribution contrib = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(sleep.factId()),
                List.of(sleep),
                true);
        stubSendPath("现在体重多少", "编造 888", List.of(contrib));

        when(replyGuard.validate(any(), any(), eq("编造 888"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        AssistantConstants.P13_SAFE_REPLY,
                        AssistantConstants.SAFETY_NONE));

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

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command("现在体重多少"), events::add);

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
    void groundingFail_p13AlsoFails_emitsError() {
        stubSendPath("最近指标怎么样", "编造 777", List.of());

        when(replyGuard.validate(any(), any(), eq("编造 777"), any(), any(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));
        when(replyGuard.validate(any(), any(), eq(AssistantConstants.P13_SAFE_REPLY), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL));

        AiMessage finished = new AiMessage();
        finished.setId("a1");
        when(conversationService.finishAssistant(
                        anyString(),
                        eq(AiMessageStatusEnum.FAILED),
                        eq(""),
                        any(),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq("GROUNDING_FAIL")))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a1", "ASSISTANT", "FAILED", "", "STATUS", "GROUNDING_FAIL", null, List.of()));

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command("最近指标怎么样"), events::add);

        assertTrue(events.stream().anyMatch(e -> "error".equals(e.get("event"))));
        assertTrue(events.stream().noneMatch(e -> "done".equals(e.get("event"))));
        verify(conversationService)
                .saveAudit(org.mockito.ArgumentMatchers.argThat(
                        a -> AssistantConstants.SAFETY_GROUNDING_FAIL.equals(a.getSafetyAction())));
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
                        List.of("getVitalTrends"),
                        AssistantIntentEnum.STATUS,
                        List.of(),
                        contribs));
    }

    private static AssistantSendCommand command(String content) {
        return new AssistantSendCommand("a", "p", "t", "S", content, "c1", null);
    }
}
