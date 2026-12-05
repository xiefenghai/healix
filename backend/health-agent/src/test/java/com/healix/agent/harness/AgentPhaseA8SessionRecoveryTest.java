package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.AssistantInputGuard;
import com.healix.agent.assistant.AssistantPromptComposer;
import com.healix.agent.assistant.AssistantReplyGuard;
import com.healix.agent.assistant.AssistantSendCommand;
import com.healix.agent.assistant.PatientAssistantDailyCap;
import com.healix.agent.assistant.PatientAssistantFacade;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.react.StaffAgentTurnContext;
import com.healix.agent.react.StaffCockpitAgent;
import com.healix.agent.react.StaffReActRunner;
import com.healix.agent.support.AiUsageGuard;
import com.healix.core.agent.enums.AgentTypeEnum;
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
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.StringUtils;

/**
 * A8：B/C 会话持久化与找回。
 * B：真实 Invoker + StaffReActRunner + PlannerGuard + Gateway 落库条件（内存会话）。
 * C：真实 Facade 落库调用链（conversationService 用 Mockito 捕获；不绕过 Runtime 生命周期打开）。
 */
@ExtendWith(MockitoExtension.class)
class AgentPhaseA8SessionRecoveryTest {

    static final class CareProbe {
        final AtomicInteger runs = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "carePlanFromChip",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.LLM_TEXT,
                effect = AgentToolEffect.DRAFT_WRITE)
        public String carePlanFromChip() {
            runs.incrementAndGet();
            StaffAgentTurnContext turn = StaffAgentTurnContext.require();
            turn.record(new AgentResponse(
                    turn.sessionId(),
                    AgentCapability.CARE_PLAN.name(),
                    "CARE_PLAN_GENERATE",
                    "方案草稿已就绪，可打开编辑器精修",
                    List.of(),
                    List.of(),
                    Map.of("draftId", "d-1")));
            return "OK";
        }
    }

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

    @AfterEach
    void cleanup() {
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
        if (StaffAgentTurnContext.current() != null) {
            StaffAgentTurnContext.close();
        }
        MDC.clear();
    }

    @Test
    void b_toolStructured_thenClientGoneBlocksPlanner_sessionStoreKeepsResult() {
        CareProbe probe = new CareProbe();
        AgentToolInvoker invoker = invokerCare(probe);
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(true))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("sess-b")
                .staffId("s1"));
        ctx.replaceAllowedTools(Set.of(), Set.of("carePlanFromChip"));

        AgentResponse response = runner.run(
                new AgentChatCommand("t", "o", "s1", "p1", "sess-b", "生成方案", "CARE_PLAN", null, null, List.of()),
                "sess-b",
                List.of(),
                "患者",
                null,
                AgentCapability.CARE_PLAN);
        assertEquals(1, probe.runs.get());
        assertEquals(AgentCapability.CARE_PLAN.name(), response.capability());
        assertTrue(StringUtils.hasText(response.reply()));

        ctx.markClientGone("CLIENT_GONE");
        AtomicInteger plannerHttp = new AtomicInteger();
        PlannerChatModelGuard guard = new PlannerChatModelGuard(
                new ChatLanguageModel() {
                    @Override
                    public Response<dev.langchain4j.data.message.AiMessage> generate(List<ChatMessage> messages) {
                        plannerHttp.incrementAndGet();
                        return Response.from(dev.langchain4j.data.message.AiMessage.from("x"));
                    }
                },
                AgentToolRegistry.of(List.of()));
        assertThrows(
                AgentExecutionAbortedException.class, () -> guard.generate(List.of(UserMessage.from("final"))));
        assertEquals(0, plannerHttp.get());

        List<Map<String, Object>> sessionStore = new ArrayList<>();
        if (StringUtils.hasText(response.reply())) {
            sessionStore.add(Map.of(
                    "role",
                    "ASSISTANT",
                    "content",
                    response.reply(),
                    "capability",
                    response.capability()));
        }
        assertEquals(1, sessionStore.size());
        assertEquals("方案草稿已就绪，可打开编辑器精修", sessionStore.get(0).get("content"));

        assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("carePlanFromChip"));
        assertEquals(1, probe.runs.get());
        ctx.closeCompleted();
    }

    @Test
    void b_plannerAbortAfterStructured_prefersCardOverAbortText() {
        CareProbe probe = new CareProbe();
        AgentToolInvoker invoker = invokerCare(probe);
        StaffCockpitAgent agent = org.mockito.Mockito.mock(StaffCockpitAgent.class);
        when(agent.handle(anyString(), anyString())).thenAnswer(inv -> {
            invoker.invokeDirect("carePlanFromChip");
            AgentExecutionContext.require().markClientGone("CLIENT_GONE");
            throw new AgentExecutionAbortedException(AgentAbortReason.CLIENT_GONE, "CLIENT_GONE");
        });
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        ReflectionTestUtils.setField(runner, "staffCockpitAgent", agent);

        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(true))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("sess-b2"));
        ctx.replaceAllowedTools(Set.of(), Set.of("carePlanFromChip"));

        AgentResponse response = runner.run(
                new AgentChatCommand("t", "o", "s1", "p1", "sess-b2", "帮我做方案", null, null, null, List.of()),
                "sess-b2",
                List.of(),
                "患者",
                null,
                null);
        assertEquals(1, probe.runs.get());
        assertEquals(AgentCapability.CARE_PLAN.name(), response.capability());
        assertEquals("方案草稿已就绪，可打开编辑器精修", response.reply());
        assertFalse(AgentErrors.STAFF_CLIENT_GONE.equals(response.reply()));
        ctx.closeCompleted();
    }

    @Test
    void b_emptyReply_skipsSessionAppend_documentsBoundary() {
        AgentResponse empty = new AgentResponse(
                "sess", AgentCapability.CARE_PLAN.name(), "CARE_PLAN_GENERATE", "", List.of(), List.of(), Map.of());
        List<String> appended = new ArrayList<>();
        if (StringUtils.hasText(empty.reply())) {
            appended.add(empty.reply());
        }
        assertTrue(appended.isEmpty());
    }

    @Test
    void c_facadePersistsCompletedBody_fromRunnerFallback() {
        when(consentService.hasConsented("acc", "p1")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("sess-c");
        when(conversationService.requireOwnedSession("acc", "p1", "sess-c")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u1");
        AiMessage asst = new AiMessage();
        asst.setId("a1");
        when(conversationService.prepareTurn(session, "最近血压怎么样", "cmsg-1"))
                .thenReturn(new PreparedTurn(session, user, asst, false));
        when(accessGuard.isInCare("p1")).thenReturn(true);
        when(inputGuard.check("最近血压怎么样"))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));
        when(llmClient.isEnabled()).thenReturn(false);

        PatientReActRunner react = org.mockito.Mockito.mock(PatientReActRunner.class);
        when(react.plannerReady()).thenReturn(false);
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice slice = new AssistantFactSheet.Slice();
        slice.setCode("TREND");
        slice.setStatus("OK");
        sheet.getSlices().add(slice);
        when(react.run(
                        anyString(),
                        anyString(),
                        nullable(String.class),
                        anyString(),
                        anyBoolean(),
                        anyString(),
                        nullable(String.class),
                        any(),
                        any()))
                .thenReturn(new PatientReActRunner.RunResult(
                        "根据已读取的体征，血压大致平稳。",
                        sheet,
                        null,
                        false,
                        com.healix.agent.assistant.evidence.DraftOrigin.DETERMINISTIC,
                        false,
                        List.of("getVitalTrends"),
                        AssistantIntentEnum.STATUS,
                        List.of(),
                        List.of(),
                        null));
        when(replyGuard.validate(any(), any(), anyString(), any()))
                .thenReturn(new AssistantReplyGuard.Result(
                        AssistantReplyGuard.Outcome.OK,
                        "根据已读取的体征，血压大致平稳。",
                        AssistantConstants.SAFETY_NONE));

        AiMessage finished = new AiMessage();
        finished.setId("a1");
        finished.setContent("根据已读取的体征，血压大致平稳。");
        when(conversationService.finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        eq("根据已读取的体征，血压大致平稳。"),
                        anyString(),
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
                        "根据已读取的体征，血压大致平稳。",
                        "STATUS",
                        null,
                        null,
                        List.of()));

        PatientAssistantFacade facade = newFacade(react);
        facade.send(
                new AssistantSendCommand("acc", "p1", "t", "sess-c", "最近血压怎么样", "cmsg-1", "STATUS"),
                null,
                () -> true,
                () -> "CLIENT_GONE",
                id -> {});

        ArgumentCaptor<String> contentCap = ArgumentCaptor.forClass(String.class);
        verify(conversationService, atLeastOnce())
                .finishAssistant(
                        eq("a1"),
                        eq(AiMessageStatusEnum.COMPLETED),
                        contentCap.capture(),
                        anyString(),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        nullable(String.class));
        assertEquals("根据已读取的体征，血压大致平稳。", contentCap.getValue());
    }

    @Test
    void c_contextAbort_finishAssistantFailedEmpty() {
        when(consentService.hasConsented("acc", "p1")).thenReturn(true);
        AiSession session = new AiSession();
        session.setId("sess-c2");
        when(conversationService.requireOwnedSession("acc", "p1", "sess-c2")).thenReturn(session);
        AiMessage user = new AiMessage();
        user.setId("u2");
        AiMessage asst = new AiMessage();
        asst.setId("a2");
        when(conversationService.prepareTurn(session, "你好", "cmsg-2"))
                .thenReturn(new PreparedTurn(session, user, asst, false));
        when(accessGuard.isInCare("p1")).thenReturn(false);
        when(inputGuard.check("你好"))
                .thenReturn(new AssistantInputGuard.Result(AssistantInputGuard.Kind.NONE, null));

        PatientReActRunner react = org.mockito.Mockito.mock(PatientReActRunner.class);
        when(react.plannerReady()).thenReturn(true);
        when(react.run(
                        anyString(),
                        anyString(),
                        nullable(String.class),
                        anyString(),
                        anyBoolean(),
                        anyString(),
                        nullable(String.class),
                        any(),
                        any()))
                .thenThrow(new AgentExecutionAbortedException(
                        AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING"));

        AiMessage finished = new AiMessage();
        finished.setId("a2");
        finished.setContent("");
        when(conversationService.finishAssistant(
                        eq("a2"),
                        eq(AiMessageStatusEnum.FAILED),
                        eq(""),
                        anyString(),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq("CONTEXT_ERROR")))
                .thenReturn(finished);
        when(conversationService.toMessageDto(any(), anyBoolean()))
                .thenReturn(new MessageDto("a2", "ASSISTANT", "FAILED", "", null, "CONTEXT_ERROR", null, List.of()));

        PatientAssistantFacade facade = newFacade(react);
        facade.send(new AssistantSendCommand("acc", "p1", "t", "sess-c2", "你好", "cmsg-2", null), null);

        verify(conversationService)
                .finishAssistant(
                        eq("a2"),
                        eq(AiMessageStatusEnum.FAILED),
                        eq(""),
                        anyString(),
                        eq(false),
                        nullable(Integer.class),
                        nullable(Integer.class),
                        eq("CONTEXT_ERROR"));
    }

    private PatientAssistantFacade newFacade(PatientReActRunner react) {
        AgentHarnessProperties harness = new AgentHarnessProperties();
        PatientAssistantFacade facade = new PatientAssistantFacade(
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
                react,
                new com.healix.agent.assistant.evidence.PatientReplyFinalizer(
                        new com.healix.agent.assistant.evidence.EvidenceValidator(),
                        new com.healix.agent.assistant.evidence.FallbackAnswerBuilder()),
                new AgentToolPolicy(new AgentToolRegistry(harness), harness),
                harness);
        ReflectionTestUtils.setField(facade, "patientEnabled", true);
        return facade;
    }

    private static AgentToolInvoker invokerCare(CareProbe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(CareProbe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }
}
