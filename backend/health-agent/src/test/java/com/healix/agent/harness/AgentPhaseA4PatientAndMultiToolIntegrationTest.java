package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.OpenAiCompatibleMockServer;
import com.healix.common.exception.BusinessException;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.Result;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A4 补充：PATIENT 真实集成；MODEL 多工具 toolCallId 经生产 Invoker。
 * 不改生产代码；执行链路仍为 AiServices → ToolProvider → ToolExecutor → invokeFromModel。
 */
class AgentPhaseA4PatientAndMultiToolIntegrationTest {

    interface PlannerAgent {
        Result<String> handle(@MemoryId String executionId, @UserMessage String envelope);
    }

    /** 最小 PATIENT 工具集，走生产 Registry / ToolProvider / Invoker。 */
    static final class PatientTools {
        final AtomicInteger listCapabilitiesRuns = new AtomicInteger();
        final AtomicInteger getPlanAndGoalsRuns = new AtomicInteger();
        final AtomicInteger getVitalTrendsRuns = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "listCapabilities",
                agentType = AgentTypeEnum.PATIENT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("列出助手能力")
        public String listCapabilities() {
            listCapabilitiesRuns.incrementAndGet();
            return "caps-ok";
        }

        @AgentToolMeta(
                toolCode = "getPlanAndGoals",
                agentType = AgentTypeEnum.PATIENT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true,
                missingPatientMessage = "ERROR: 未选就诊人")
        @Tool("查询方案与目标")
        public String getPlanAndGoals() {
            getPlanAndGoalsRuns.incrementAndGet();
            return "plan-ok";
        }

        @AgentToolMeta(
                toolCode = "getVitalTrends",
                agentType = AgentTypeEnum.PATIENT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true,
                missingPatientMessage = "ERROR: 未选就诊人")
        @Tool("查询指标趋势")
        public String getVitalTrends() {
            getVitalTrendsRuns.incrementAndGet();
            return "vitals-ok";
        }
    }

    /** 多工具：成功 + 业务失败，验证 toolCallId 各自保留。 */
    static final class MultiTools {
        final List<String> runOrder = new CopyOnWriteArrayList<>();

        @AgentToolMeta(
                toolCode = "orgBrief",
                agentType = AgentTypeEnum.CARE_COPILOT,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("机构摘要")
        public String orgBrief() {
            runOrder.add("orgBrief");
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
            runOrder.add("patientContext");
            return "patient-ok";
        }

        @AgentToolMeta(
                toolCode = "answerGeneralChat",
                agentType = AgentTypeEnum.CARE_COPILOT,
                category = AgentToolCategory.LLM_TEXT,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("业务问答")
        public String answerGeneralChat() {
            runOrder.add("answerGeneralChat");
            throw new BusinessException(422, "boom-for-partial-failure");
        }
    }

    /** 仅记录模型下发的 toolCallId，仍委托生产 Provider 生成的执行器。 */
    static final class RecordingToolProvider implements ToolProvider {
        private final ToolProvider delegate;
        final List<String> seenCallIds = new CopyOnWriteArrayList<>();
        final List<String> seenNames = new CopyOnWriteArrayList<>();
        final List<String> returnedTexts = new CopyOnWriteArrayList<>();

        RecordingToolProvider(ToolProvider delegate) {
            this.delegate = delegate;
        }

        @Override
        public ToolProviderResult provideTools(dev.langchain4j.service.tool.ToolProviderRequest request) {
            ToolProviderResult raw = delegate.provideTools(request);
            ToolProviderResult.Builder builder = ToolProviderResult.builder();
            for (Map.Entry<ToolSpecification, ToolExecutor> e : raw.tools().entrySet()) {
                ToolExecutor production = e.getValue();
                builder.add(e.getKey(), (toolRequest, memoryId) -> {
                    seenCallIds.add(toolRequest.id());
                    seenNames.add(toolRequest.name());
                    String text = production.execute(toolRequest, memoryId);
                    returnedTexts.add(text);
                    return text;
                });
            }
            return builder.build();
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
    void patientModelPathExecutesAllowedToolViaInvokerAndCountsPlanner() throws Exception {
        PatientTools tools = new PatientTools();
        AgentToolRegistry registry = registryOfPatient(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("listCapabilities"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.PATIENT))
                    .build();

            AgentExecutionContext ctx = openPatient(
                    Set.of("listCapabilities", "getPlanAndGoals", "getVitalTrends"),
                    Set.of("listCapabilities"));
            try {
                String out = agent.handle(ctx.executionId(), "我能看什么").content();
                assertEquals("done", out);
                assertEquals(1, tools.listCapabilitiesRuns.get());
                assertEquals(0, tools.getPlanAndGoalsRuns.get());
                assertEquals(2, ctx.plannerRequests());
                assertEquals(1, ctx.toolCalls());
                assertEquals(1, ctx.toolRounds());
                assertTrue(
                        server.bodies.stream().anyMatch(b -> b.contains("tool_call_id")),
                        "PATIENT 工具结果必须经真实 tool_call_id 回传");
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void patientUnregisteredAndUnauthorizedToolsDoNotExecute() throws Exception {
        PatientTools tools = new PatientTools();
        AgentToolRegistry registry = registryOfPatient(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);

        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("noSuchPatientTool"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.PATIENT))
                    .build();
            AgentExecutionContext ctx = openPatient(Set.of("listCapabilities"), Set.of("listCapabilities"));
            try {
                AgentExecutionAbortedException aborted = assertThrows(
                        AgentExecutionAbortedException.class,
                        () -> agent.handle(ctx.executionId(), "missing"));
                assertEquals(AgentAbortReason.TOOL_NOT_FOUND, aborted.reason());
                assertEquals(0, tools.listCapabilitiesRuns.get());
            } finally {
                ctx.closeCompleted();
            }
        }

        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("getVitalTrends"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.PATIENT))
                    .build();
            // 快照未授权 getVitalTrends
            AgentExecutionContext ctx = openPatient(Set.of("listCapabilities"), Set.of("listCapabilities"));
            try {
                AgentExecutionAbortedException aborted = assertThrows(
                        AgentExecutionAbortedException.class,
                        () -> agent.handle(ctx.executionId(), "denied"));
                assertEquals(AgentAbortReason.TOOL_NOT_ALLOWED, aborted.reason());
                assertEquals(0, tools.getVitalTrendsRuns.get());
                assertEquals(0, tools.listCapabilitiesRuns.get());
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void modelMultiToolCallIdsReachInvokerAndRoundTrip() throws Exception {
        MultiTools tools = new MultiTools();
        AgentToolRegistry registry = registryOfStaff(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        AgentRuntimeToolProvider productionProvider =
                new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT);
        RecordingToolProvider recording = new RecordingToolProvider(productionProvider);

        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            // 假服务按顺序赋 id=c1、c2
            server.nextToolCalls.set(List.of("orgBrief", "patientContext"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(recording)
                    .build();

            AgentExecutionContext ctx = openStaff(
                    Set.of("orgBrief", "patientContext", "answerGeneralChat"),
                    Set.of("orgBrief", "patientContext"));
            try {
                String out = agent.handle(ctx.executionId(), "请加载机构与患者").content();
                assertEquals("done", out);
                assertEquals(List.of("orgBrief", "patientContext"), tools.runOrder);
                assertEquals(List.of("c1", "c2"), recording.seenCallIds);
                assertEquals(List.of("orgBrief", "patientContext"), recording.seenNames);
                assertEquals(List.of("org-ok", "patient-ok"), recording.returnedTexts);
                assertEquals(2, ctx.toolCalls());
                assertEquals(2, ctx.plannerRequests());

                // 回传请求须同时带两个原始 tool_call_id（空白已剥离）
                assertTrue(
                        server.bodies.stream().anyMatch(b -> b.contains("tool_call_id\":\"c1\"")),
                        "bodies missing c1: " + server.bodies);
                assertTrue(
                        server.bodies.stream().anyMatch(b -> b.contains("tool_call_id\":\"c2\"")),
                        "bodies missing c2: " + server.bodies);
                assertTrue(
                        server.bodies.stream()
                                .anyMatch(b -> b.contains("tool_call_id\":\"c1\"") && b.contains("org-ok")),
                        "c1 结果未按 id 回传");
                assertTrue(
                        server.bodies.stream()
                                .anyMatch(b -> b.contains("tool_call_id\":\"c2\"") && b.contains("patient-ok")),
                        "c2 结果未按 id 回传");
            } finally {
                ctx.closeCompleted();
            }
        }
    }

    @Test
    void modelMultiToolPartialFailureKeepsSeparateCallIds() throws Exception {
        MultiTools tools = new MultiTools();
        AgentToolRegistry registry = registryOfStaff(tools);
        AgentToolInvoker invoker = AgentToolInvoker.forTests(registry, tools);
        RecordingToolProvider recording =
                new RecordingToolProvider(new AgentRuntimeToolProvider(registry, invoker, AgentTypeEnum.CARE_COPILOT));

        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            // c1 成功，c2 业务失败（MODEL 路径转 ERROR 字符串，不中止 handle）
            server.nextToolCalls.set(List.of("orgBrief", "answerGeneralChat"));
            PlannerAgent agent = AiServices.builder(PlannerAgent.class)
                    .chatLanguageModel(new PlannerChatModelGuard(openAi(server.baseUrl()), registry))
                    .toolProvider(recording)
                    .build();

            AgentExecutionContext ctx = openStaff(
                    Set.of("orgBrief", "patientContext", "answerGeneralChat"),
                    Set.of("orgBrief", "answerGeneralChat"));
            try {
                String out = agent.handle(ctx.executionId(), "摘要并问答").content();
                assertEquals("done", out);
                assertEquals(List.of("orgBrief", "answerGeneralChat"), tools.runOrder);
                assertEquals(List.of("c1", "c2"), recording.seenCallIds);
                assertEquals("org-ok", recording.returnedTexts.get(0));
                assertTrue(
                        recording.returnedTexts.get(1).startsWith("ERROR:"),
                        "失败工具应独立返回 ERROR 文本: " + recording.returnedTexts.get(1));
                assertEquals(2, ctx.toolCalls());

                assertTrue(server.bodies.stream()
                        .anyMatch(b -> b.contains("tool_call_id\":\"c1\"") && b.contains("org-ok")));
                assertTrue(
                        server.bodies.stream().anyMatch(b -> b.contains("tool_call_id\":\"c2\"")),
                        "失败工具仍须按 c2 回传，不得丢失 id");
                // 成功结果不得被失败覆盖：仍能看到 c1+org-ok
                long bodiesWithBothIds = server.bodies.stream()
                        .filter(b -> b.contains("tool_call_id\":\"c1\"") && b.contains("tool_call_id\":\"c2\""))
                        .count();
                assertTrue(bodiesWithBothIds >= 1, "同一次回传应同时携带 c1 与 c2");
            } finally {
                ctx.closeCompleted();
            }
        }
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

    private static AgentToolRegistry registryOfPatient(PatientTools tools) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(List.of(
                new AgentToolRegistry.ScanTarget(PatientTools.class, AgentTypeEnum.PATIENT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolRegistry.of(scanned.definitions());
    }

    private static AgentToolRegistry registryOfStaff(MultiTools tools) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(List.of(
                new AgentToolRegistry.ScanTarget(MultiTools.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolRegistry.of(scanned.definitions());
    }

    private static AgentExecutionContext openPatient(Set<String> model, Set<String> direct) {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient(false))
                .peopleId("p1")
                .sessionId("S")
                .inCare(true));
        ctx.replaceAllowedTools(model, direct);
        return ctx;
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
