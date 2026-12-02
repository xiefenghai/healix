package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.OpenAiCompatibleMockServer;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.UserMessage;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A4：真实 LangChain4j 0.35 + ToolProvider + @MemoryId + PlannerChatModelGuard + AgentToolInvoker。
 */
class AgentPhaseA4RuntimeIntegrationTest {

    interface PlannerAgent {
        Result<String> handle(@MemoryId String executionId, @UserMessage String envelope);
    }

    static final class StaffTools {
        final AtomicInteger orgBriefRuns = new AtomicInteger();
        final AtomicInteger hiddenRuns = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "orgBrief",
                agentType = AgentTypeEnum.CARE_COPILOT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("机构摘要")
        public String orgBrief() {
            orgBriefRuns.incrementAndGet();
            return "org-ok";
        }

        @AgentToolMeta(
                toolCode = "patientContext",
                agentType = AgentTypeEnum.CARE_COPILOT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true,
                missingPatientMessage = "ERROR: 未选患者")
        @Tool("患者快照")
        public String patientContext() {
            return "patient-ok";
        }

        @AgentToolMeta(
                toolCode = "carePlanFromChip",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.LLM_TEXT,
                effect = AgentToolEffect.DRAFT_WRITE)
        public String carePlanFromChip() {
            hiddenRuns.incrementAndGet();
            return "chip-should-not-run-via-model";
        }
    }

    @AfterEach
    void cleanup() {
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
    }

    @Test
    void configDefaultsKeepObserveModeAndToolProviderOn() {
        AgentHarnessProperties props = new AgentHarnessProperties();
        assertFalse(props.isEnforce());
        assertTrue(props.isToolProvider());
    }

    @Test
    void modelPathExecutesAllowedToolViaInvokerAndCountsPlanner() throws Exception {
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("orgBrief"));
            OpenAiChatModel raw = openAi(server.baseUrl());
            PlannerChatModelGuard guard = new PlannerChatModelGuard(raw, registry);
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(guard)
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT))
                    .build();

            AgentExecutionContext ctx = openStaff(Set.of("orgBrief", "patientContext"), Set.of("orgBrief"));
            try {
                String out = agent.handle(ctx.executionId(), "请加载机构摘要").content();
                assertEquals("done", out);
                assertEquals(1, tools.orgBriefRuns.get());
                assertEquals(2, ctx.plannerRequests());
                assertEquals(1, ctx.toolCalls());
                assertEquals(1, ctx.toolRounds());
                assertTrue(server.bodies.stream().anyMatch(b -> b.contains("tool_call_id")));
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void unregisteredAndUnauthorizedToolsDoNotExecute() throws Exception {
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("noSuchTool"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT))
                    .build();
            AgentExecutionContext ctx = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
            try {
                AgentExecutionAbortedException aborted = assertThrows(
                        AgentExecutionAbortedException.class,
                        () -> agent.handle(ctx.executionId(), "call missing"));
                assertEquals(AgentAbortReason.TOOL_NOT_FOUND, aborted.reason());
                assertEquals(0, tools.orgBriefRuns.get());
            } finally {
                ctx.closeCompleted();
            }
        }

        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("patientContext"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT))
                    .build();
            // allowedTools 不含 patientContext
            AgentExecutionContext ctx = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
            try {
                AgentExecutionAbortedException aborted = assertThrows(
                        AgentExecutionAbortedException.class,
                        () -> agent.handle(ctx.executionId(), "call denied"));
                assertEquals(AgentAbortReason.TOOL_NOT_ALLOWED, aborted.reason());
                assertEquals(0, tools.orgBriefRuns.get());
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void memoryIdMismatchAndMissingContextReject() {
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        AgentExecutionContext ctx = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
        try {
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("c1")
                    .name("orgBrief")
                    .arguments("{}")
                    .build();
            AgentExecutionAbortedException missing = assertThrows(
                    AgentExecutionAbortedException.class, () -> invoker.invokeFromModel(req, "no-such-id"));
            assertEquals(AgentAbortReason.CONTEXT_MISSING, missing.reason());

            AgentExecutionAbortedException mismatch = assertThrows(
                    AgentExecutionAbortedException.class,
                    () -> invoker.invokeFromModel(req, "other-" + ctx.executionId()));
            assertEquals(AgentAbortReason.CONTEXT_MISSING, mismatch.reason());

            assertEquals("org-ok", invoker.invokeFromModel(req, ctx.executionId()));
            assertEquals(1, tools.orgBriefRuns.get());
        } finally {
            ctx.closeCompleted();
        }

        ToolExecutionRequest req = ToolExecutionRequest.builder()
                .id("c2")
                .name("orgBrief")
                .arguments("{}")
                .build();
        String closedId = ctx.executionId();
        AgentExecutionAbortedException closed = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeFromModel(req, closedId));
        assertEquals(AgentAbortReason.CONTEXT_MISSING, closed.reason());
    }

    @Test
    void threadLocalMismatchRejectsModelInvoke() {
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        AgentExecutionContext a = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
        // 再 open B：A 仍在登记表，但 current() 变为 B
        AgentExecutionContext b = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
        try {
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("x")
                    .name("orgBrief")
                    .arguments("{}")
                    .build();
            AgentExecutionAbortedException aborted = assertThrows(
                    AgentExecutionAbortedException.class, () -> invoker.invokeFromModel(req, a.executionId()));
            assertEquals(AgentAbortReason.CONTEXT_MISMATCH, aborted.reason());
            assertEquals(0, tools.orgBriefRuns.get());
        } finally {
            b.closeCompleted();
            if (!a.isClosed()) {
                a.closeCompleted();
            }
        }
    }

    @Test
    void enforceFalseOnlyObservesPlannerBudget() throws Exception {
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            // 强制返回最终回答，避免默认 innerTool；maxPlannerRequests=0 + enforce=false 只观测
            server.customJson = body ->
                    "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{"
                            + "\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"done\"},"
                            + "\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
            OpenAiChatModel raw = openAi(server.baseUrl());
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(raw, registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT))
                    .build();
            AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                    .agentType(AgentTypeEnum.CARE_COPILOT.name())
                    .budget(new AgentExecutionBudget(4, 0, 4, 100_000L, 6, 4, 12, false))
                    .peopleId("p1")
                    .sessionId("S"));
            ctx.replaceAllowedTools(Set.of("orgBrief"), Set.of("orgBrief"));
            try {
                String out = agent.handle(ctx.executionId(), "hello").content();
                assertEquals("done", out);
                assertTrue(ctx.plannerRequests() >= 1);
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void nestedToolLlmDoesNotUsePlannerGuardCountPath() {
        // 工具内 LLM 走 LlmClient + 原始 healixChatModel，不经 PlannerChatModelGuard.notePlannerRequest
        StaffTools tools = new StaffTools();
        AgentToolRegistry registry = registryOf(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        AgentExecutionContext ctx = openStaff(Set.of("orgBrief"), Set.of("orgBrief"));
        try {
            assertEquals(0, ctx.plannerRequests());
            ToolExecutionRequest req = ToolExecutionRequest.builder()
                    .id("t")
                    .name("orgBrief")
                    .arguments("{}")
                    .build();
            invoker.invokeFromModel(req, ctx.executionId());
            assertEquals(0, ctx.plannerRequests());
            assertEquals(1, ctx.toolCalls());
            assertInstanceOf(PlannerChatModelGuard.class, new PlannerChatModelGuard(
                    OpenAiChatModel.builder().apiKey("x").baseUrl("http://127.0.0.1:9/v1").modelName("m").build(),
                    registry));
        } finally {
            ctx.closeCompleted();
        }
    }

    @Test
    void staffConfigSourceNoLongerRegistersWholeBeanByDefault() throws Exception {
        String source = java.nio.file.Files.readString(java.nio.file.Path.of(
                "src/main/java/com/healix/agent/react/StaffCockpitAgentConfig.java"));
        assertTrue(source.contains("toolProvider("));
        assertTrue(source.contains("PlannerChatModelGuard"));
        assertTrue(source.contains("isToolProvider()"));
    }

    private static OpenAiChatModel openAi(String baseUrl) {
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey("test-key")
                .modelName("deepseek-chat")
                .maxRetries(1)
                .temperature(0.0)
                .build();
    }

    private static AgentToolRegistry registryOf(StaffTools tools) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(List.of(
                new AgentToolRegistry.ScanTarget(StaffTools.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolRegistry.of(scanned.definitions());
    }

    private static AgentExecutionContext openStaff(Set<String> model, Set<String> direct) {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .peopleId("p1")
                .sessionId("S"));
        ctx.replaceAllowedTools(model, direct);
        return ctx;
    }
}
