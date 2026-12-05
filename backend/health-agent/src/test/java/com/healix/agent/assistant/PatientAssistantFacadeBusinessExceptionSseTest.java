package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentToolPolicy;
import com.healix.agent.harness.AgentToolRegistry;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.support.AiUsageGuard;
import com.healix.common.exception.BusinessException;
import com.healix.core.assistant.domain.AiMessage;
import com.healix.core.assistant.domain.AiSession;
import com.healix.core.assistant.dto.MessageDto;
import com.healix.core.assistant.dto.PreparedTurn;
import com.healix.core.assistant.enums.AiMessageStatusEnum;
import com.healix.core.assistant.service.AssistantAccessGuard;
import com.healix.core.assistant.service.AssistantConsentService;
import com.healix.core.assistant.service.AssistantConversationService;
import com.healix.core.assistant.service.CareServiceEntryService;
import com.healix.core.assistant.service.InsightQueryService;
import com.healix.core.assistant.service.InsightRuleService;
import com.healix.core.assistant.service.TrendSummaryService;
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
 * BusinessException 流式终态：单次 error、A6 文案、无 done、统一收尾一次、不向外抛出。
 *
 * <p>层级：Facade 单元（mock 依赖）；不声称覆盖真实 Spring MVC Controller 集成。
 */
@ExtendWith(MockitoExtension.class)
class PatientAssistantFacadeBusinessExceptionSseTest {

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
    void businessException_emitsSingleError_noDone_noRethrow_unifiedFinishOnce() {
        stubTurnReady();
        when(patientReActRunner.plannerReady()).thenReturn(false);
        when(llmClient.isEnabled()).thenReturn(false);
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
                .thenThrow(new BusinessException(422, "患者未入组"));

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
                        eq("422")))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a1", "ASSISTANT", "FAILED", "", "CHITCHAT", "422", null, List.of()));

        List<Map<String, Object>> events = new ArrayList<>();
        Map<String, Object> result = assertDoesNotThrow(() -> facade.send(command("你好"), events::add));

        long errorCount = events.stream().filter(e -> "error".equals(e.get("event"))).count();
        long doneCount = events.stream().filter(e -> "done".equals(e.get("event"))).count();
        assertEquals(1, errorCount);
        assertEquals(0, doneCount);

        Map<?, ?> errData = (Map<?, ?>) events.stream()
                .filter(e -> "error".equals(e.get("event")))
                .findFirst()
                .orElseThrow()
                .get("data");
        assertEquals("422", errData.get("code"));
        assertEquals("患者未入组", errData.get("message"));

        verify(conversationService, times(1))
                .finishAssistant(
                        anyString(),
                        eq(AiMessageStatusEnum.FAILED),
                        eq(""),
                        any(),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq("422"));
        verify(conversationService, times(1)).saveAudit(any());
        assertTrue(result.containsKey("assistantMessage"));
        // 统一收尾已 close；流式路径不得向外抛 BusinessException
        assertNull(AgentExecutionContext.current());
    }

    @Test
    void businessException_unsafeSqlMessage_sanitized_noRawLeak() {
        stubTurnReady();
        when(patientReActRunner.plannerReady()).thenReturn(false);
        when(llmClient.isEnabled()).thenReturn(false);
        String raw = "Duplicate entry 'x' for key 'PRIMARY'";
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
                .thenThrow(new BusinessException(500, raw));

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
                        eq("500")))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a1", "ASSISTANT", "FAILED", "", "CHITCHAT", "500", null, List.of()));

        List<Map<String, Object>> events = new ArrayList<>();
        facade.send(command("你好"), events::add);

        assertEquals(1, events.stream().filter(e -> "error".equals(e.get("event"))).count());
        assertEquals(0, events.stream().filter(e -> "done".equals(e.get("event"))).count());

        Map<?, ?> errData = (Map<?, ?>) events.stream()
                .filter(e -> "error".equals(e.get("event")))
                .findFirst()
                .orElseThrow()
                .get("data");
        String msg = String.valueOf(errData.get("message"));
        String expected = AgentErrors.userText(new BusinessException(500, raw), "助手");
        assertEquals(expected, msg);
        assertFalse(msg.contains("Duplicate"));
        assertFalse(msg.contains("PRIMARY"));
        assertFalse(msg.contains(raw));
    }

    private void stubTurnReady() {
        when(consentService.hasConsented("a", "p")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("S");
        when(conversationService.requireOwnedSession("a", "p", "S")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage assistant = new AiMessage();
        assistant.setId("a1");
        when(conversationService.prepareTurn(session, "你好", "c1"))
                .thenReturn(new PreparedTurn(session, user, assistant, false));
        when(accessGuard.isInCare("p")).thenReturn(false);
        when(inputGuard.check("你好"))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));
        when(conversationService.recentTurns("S", "u1", 3)).thenReturn(List.of());
    }

    private static AssistantSendCommand command(String content) {
        return new AssistantSendCommand("a", "p", "t", "S", content, "c1", null);
    }
}
