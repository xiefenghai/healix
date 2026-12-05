package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.when;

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
import com.healix.core.identity.service.IdentityService;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class PatientAssistantFacadeSendContextTest {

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
    void exceptionBeforeInnerTryClosesContextAndClearsMdc() {
        stubOwnedTurn("hello", false);
        when(inputGuard.check("hello"))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));
        when(conversationService.recentTurns("S", "u1", 3)).thenThrow(new IllegalStateException("history"));

        assertThrows(IllegalStateException.class, () -> facade.send(command("hello"), null));

        assertContextCleared();
    }

    @Test
    void exceptionOnBlockedFinishClosesContext() {
        stubOwnedTurn("停药", false);
        when(inputGuard.check("停药"))
                .thenReturn(new AssistantInputGuard.Result(
                        AssistantInputGuard.Kind.MEDICATION_CHANGE, "fixed"));
        when(conversationService.finishAssistant(
                        anyString(),
                        any(),
                        any(),
                        any(),
                        anyBoolean(),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        any()))
                .thenThrow(new IllegalStateException("db"));

        assertThrows(IllegalStateException.class, () -> facade.send(command("停药"), null));

        assertContextCleared();
    }

    @Test
    void blockedTurnStillReturnsAndCloses() {
        stubOwnedTurn("停药", false);
        when(inputGuard.check("停药"))
                .thenReturn(new AssistantInputGuard.Result(
                        AssistantInputGuard.Kind.MEDICATION_CHANGE, "fixed"));
        AiMessage finished = new AiMessage();
        finished.setId("m1");
        when(conversationService.finishAssistant(
                        eq("m1"),
                        eq(AiMessageStatusEnum.BLOCKED),
                        eq("fixed"),
                        eq(AssistantIntentEnum.BLOCKED.name()),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq(AssistantInputGuard.Kind.MEDICATION_CHANGE.name())))
                .thenReturn(finished);
        MessageDto dto = new MessageDto("m1", "ASSISTANT", "BLOCKED", "fixed", "BLOCKED", "MEDICATION_CHANGE", null, List.of());
        when(conversationService.toMessageDto(any(), eq(false))).thenReturn(dto);

        var result = facade.send(command("停药"), null);

        assertEquals(dto, result.get("assistantMessage"));
        assertContextCleared();
    }

    private void stubOwnedTurn(String content, boolean replay) {
        when(consentService.hasConsented("a", "p")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("S");
        when(conversationService.requireOwnedSession("a", "p", "S")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage assistant = new AiMessage();
        assistant.setId("m1");
        when(conversationService.prepareTurn(session, content, "c1"))
                .thenReturn(new PreparedTurn(session, user, assistant, replay));
        when(accessGuard.isInCare("p")).thenReturn(false);
    }

    private static AssistantSendCommand command(String content) {
        return new AssistantSendCommand("a", "p", "t", "S", content, "c1", null);
    }

    private static void assertContextCleared() {
        assertNull(AgentExecutionContext.current());
        assertEquals(0, AgentExecutionContext.registrySize());
        assertNull(MDC.get(AgentExecutionContext.MDC_TRACE_ID));
        assertNull(MDC.get(AgentExecutionContext.MDC_EXECUTION_ID));
        assertNull(MDC.get(AgentExecutionContext.MDC_AGENT_TYPE));
    }
}
