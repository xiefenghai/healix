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
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * S5：Patient Facade 同步/SSE 契约回归（mock Runner，验证 S4 门闩后共用收尾路径未破坏）。
 *
 * <p>不改生产代码；覆盖成功 COMPLETED、SSE 事件序、门闩降级仍走 ReplyGuard。
 */
@ExtendWith(MockitoExtension.class)
class PatientAssistantFacadeS5ContractRegressionTest {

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
                new com.healix.agent.assistant.evidence.PatientReplyFinalizer(
                        new com.healix.agent.assistant.evidence.EvidenceValidator(),
                        new com.healix.agent.assistant.evidence.FallbackAnswerBuilder()),
                new AgentToolPolicy(new AgentToolRegistry(harness), harness),
                harness);
        ReflectionTestUtils.setField(facade, "patientEnabled", true);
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
    void syncSuccess_completedApiResult_goesThroughReplyGuard() {
        stubTurn("最近体重有什么变化？");
        when(patientReActRunner.plannerReady()).thenReturn(true);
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
                .thenReturn(okRun("体重近一周上升约 1.2kg。", true, List.of("getVitalTrends")));
        when(replyGuard.validate(any(), any(), anyString(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        "体重近一周上升约 1.2kg。",
                        AssistantConstants.SAFETY_NONE));
        stubFinishCompleted("体重近一周上升约 1.2kg。", "STATUS");

        Map<String, Object> result = facade.send(command("最近体重有什么变化？"), null);

        MessageDto asst = (MessageDto) result.get("assistantMessage");
        assertEquals("COMPLETED", asst.status());
        assertEquals("体重近一周上升约 1.2kg。", asst.content());
        verify(replyGuard).validate(eq("t"), eq("p"), eq("体重近一周上升约 1.2kg。"), any());
        verify(conversationService)
                .finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        eq("体重近一周上升约 1.2kg。"),
                        eq(AssistantIntentEnum.STATUS.name()),
                        eq(true),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class));
    }

    @Test
    void sseSuccess_ackProgressReplaceDone_order() {
        stubTurn("你能帮我做什么");
        when(patientReActRunner.plannerReady()).thenReturn(true);
        AtomicReference<Consumer<String>> progressSink = new AtomicReference<>();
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
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    Consumer<String> sink = inv.getArgument(8);
                    progressSink.set(sink);
                    if (sink != null) {
                        sink.accept("正在思考并查看你的记录…");
                    }
                    return okRun("我可以帮你查看健康记录与能力说明。", true, List.of("listCapabilities"));
                });
        when(replyGuard.validate(any(), any(), anyString(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        "我可以帮你查看健康记录与能力说明。",
                        AssistantConstants.SAFETY_NONE));
        stubFinishCompleted("我可以帮你查看健康记录与能力说明。", "CAPABILITY");

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command("你能帮我做什么"), events::add);

        List<String> names = events.stream().map(e -> String.valueOf(e.get("event"))).toList();
        assertTrue(names.contains("ack"));
        assertTrue(names.contains("progress"));
        assertTrue(names.contains("replace"));
        assertTrue(names.contains("done"));
        assertFalse(names.contains("error"));
        assertEquals(0, names.indexOf("ack"));
        assertTrue(names.indexOf("progress") > names.indexOf("ack"));
        assertTrue(names.indexOf("replace") > names.indexOf("progress"));
        assertTrue(names.indexOf("done") > names.indexOf("replace"));
        assertEquals(names.size() - 1, names.lastIndexOf("done"));
    }

    @Test
    void evidenceGateDegrade_modelUsedFalse_stillReplyGuardThenCompleted() {
        stubTurn("最近体重有什么变化？");
        when(patientReActRunner.plannerReady()).thenReturn(true);
        // S4 门闩不足：Runner 确定性降级，modelUsed=false，不经回答模型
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
                .thenReturn(okRun("还没有足够的个人记录供我参考。去「记录」补几条后，我就能结合你的数据来说明。", false, List.of("getVitalTrends")));
        when(replyGuard.validate(any(), any(), anyString(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        "还没有足够的个人记录供我参考。去「记录」补几条后，我就能结合你的数据来说明。",
                        AssistantConstants.SAFETY_NONE));

        AiMessage finished = new AiMessage();
        finished.setId("a1");
        when(conversationService.finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        anyString(),
                        eq(AssistantIntentEnum.STATUS.name()),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class)))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto(
                        "a1",
                        "ASSISTANT",
                        "COMPLETED",
                        "还没有足够的个人记录供我参考。去「记录」补几条后，我就能结合你的数据来说明。",
                        "STATUS",
                        null,
                        null,
                        List.of()));

        List<Map<String, Object>> events = new ArrayList<>();
        Map<String, Object> result = facade.send(command("最近体重有什么变化？"), events::add);

        verify(replyGuard).validate(any(), any(), anyString(), any());
        ArgumentCaptor<Boolean> modelUsedCap = ArgumentCaptor.forClass(Boolean.class);
        verify(conversationService)
                .finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        anyString(),
                        eq(AssistantIntentEnum.STATUS.name()),
                        modelUsedCap.capture(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class));
        assertFalse(modelUsedCap.getValue());

        List<String> names = events.stream().map(e -> String.valueOf(e.get("event"))).toList();
        assertTrue(names.contains("ack"));
        assertTrue(names.contains("replace"));
        assertTrue(names.contains("done"));
        assertFalse(names.contains("error"));
        MessageDto asst = (MessageDto) result.get("assistantMessage");
        assertEquals("COMPLETED", asst.status());
    }

    @Test
    void sseBlocked_inputGuard_ackReplaceDone_noRunner() {
        // Input Guard 早退：不读 history，故不 stub recentTurns
        when(consentService.hasConsented("a", "p")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("S");
        when(conversationService.requireOwnedSession("a", "p", "S")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage assistant = new AiMessage();
        assistant.setId("a1");
        when(conversationService.prepareTurn(session, "建议停药吗", "c1"))
                .thenReturn(new PreparedTurn(session, user, assistant, false));
        when(accessGuard.isInCare("p")).thenReturn(true);
        when(inputGuard.check("建议停药吗"))
                .thenReturn(new AssistantInputGuard.Result(
                        AssistantInputGuard.Kind.MEDICATION_CHANGE, "fixed-med"));
        AiMessage finished = new AiMessage();
        finished.setId("a1");
        when(conversationService.finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.BLOCKED),
                        eq("fixed-med"),
                        eq(AssistantIntentEnum.BLOCKED.name()),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq(AssistantInputGuard.Kind.MEDICATION_CHANGE.name())))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto(
                        "a1", "ASSISTANT", "BLOCKED", "fixed-med", "BLOCKED", "MEDICATION_CHANGE", null, List.of()));

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command("建议停药吗"), events::add);

        List<String> names = events.stream().map(e -> String.valueOf(e.get("event"))).toList();
        assertEquals(List.of("ack", "replace", "done"), names);
        verify(patientReActRunner, org.mockito.Mockito.never())
                .run(
                        anyString(),
                        anyString(),
                        anyString(),
                        any(),
                        anyBoolean(),
                        anyString(),
                        nullable(String.class),
                        any(),
                        any());
    }

    // ---- helpers ----

    private void stubTurn(String content) {
        when(consentService.hasConsented("a", "p")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("S");
        when(conversationService.requireOwnedSession("a", "p", "S")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage assistant = new AiMessage();
        assistant.setId("a1");
        when(conversationService.prepareTurn(session, content, "c1"))
                .thenReturn(new PreparedTurn(session, user, assistant, false));
        when(accessGuard.isInCare("p")).thenReturn(true);
        when(inputGuard.check(content))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));
        when(conversationService.recentTurns("S", "u1", 3)).thenReturn(List.of());
    }

    private void stubFinishCompleted(String text, String intent) {
        AiMessage finished = new AiMessage();
        finished.setId("a1");
        when(conversationService.finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        eq(text),
                        eq(intent),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class)))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a1", "ASSISTANT", "COMPLETED", text, intent, null, null, List.of()));
    }

    private static PatientReActRunner.RunResult okRun(String draft, boolean modelUsed, List<String> tools) {
        AssistantFactSheet sheet = new AssistantFactSheet();
        return new PatientReActRunner.RunResult(
                draft,
                sheet,
                null,
                false,
                com.healix.agent.assistant.evidence.DraftOrigin.MODEL,
                modelUsed,
                tools,
                tools.contains("listCapabilities") ? AssistantIntentEnum.CAPABILITY : AssistantIntentEnum.STATUS,
                List.of(),
                List.of(),
                null);
    }

    private static AssistantSendCommand command(String content) {
        return new AssistantSendCommand("a", "p", "t", "S", content, "c1", null);
    }
}
