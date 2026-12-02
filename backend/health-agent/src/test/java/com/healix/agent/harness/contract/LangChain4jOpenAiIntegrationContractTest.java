package com.healix.agent.harness.contract;

import static com.healix.agent.harness.contract.ContractFixtures.PLANNER_COUNT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.ContractFixtures.Agent;
import com.healix.agent.harness.contract.ContractFixtures.BudgetExceeded;
import com.healix.agent.harness.contract.ContractFixtures.PlannerGuard;
import com.healix.agent.harness.contract.ContractFixtures.ToolRejected;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.service.AiServices;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * A0 K20：Planner 包装 + 白名单 + 真实 {@link OpenAiChatModel} + 本地 OpenAI 兼容假服务。
 * 不以 FakePlanner 替代本类证据。
 */
class LangChain4jOpenAiIntegrationContractTest {

    private static final Set<String> REGISTRY = Set.of("orgBrief", "patientContext", "generateCarePlan");
    private static final Set<String> ALLOWED = Set.of("orgBrief", "patientContext");

    static final class RecordingTools {
        final List<String> order = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger orgBriefRuns = new AtomicInteger();
        final AtomicInteger patientContextRuns = new AtomicInteger();
        final AtomicInteger generateCarePlanRuns = new AtomicInteger();

        @Tool("机构摘要")
        public String orgBrief() {
            orgBriefRuns.incrementAndGet();
            order.add("orgBrief@" + Thread.currentThread().getName());
            return "org-ok";
        }

        @Tool("患者快照")
        public String patientContext() {
            patientContextRuns.incrementAndGet();
            order.add("patientContext@" + Thread.currentThread().getName());
            return "patient-ok";
        }

        @Tool("生成方案")
        public String generateCarePlan() {
            generateCarePlanRuns.incrementAndGet();
            order.add("generateCarePlan");
            return "plan-should-not-run";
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

    private static Agent agent(OpenAiChatModel model, int maxPlannerRequests, Object tools) {
        return AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(model, maxPlannerRequests, REGISTRY, ALLOWED))
                .tools(tools)
                .build();
    }

    @Test
    void k20_allowedToolExecutesThenFinalAnswer() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("orgBrief"));
            RecordingTools tools = new RecordingTools();
            PLANNER_COUNT.set(new int[] {0});
            try {
                String out = agent(openAi(server.baseUrl()), 5, tools).handle("请加载机构摘要").content();
                assertEquals("done", out);
                assertEquals(1, tools.orgBriefRuns.get());
                assertEquals(0, tools.generateCarePlanRuns.get());
                assertEquals(2, PLANNER_COUNT.get()[0]);
                assertTrue(
                        server.bodies.stream().anyMatch(b -> b.contains("tool_call_id")),
                        "工具结果回传必须带 tool_call_id，避免 ID 对应关系异常；bodies=" + server.bodies.size());
                assertEquals(2, server.hits.get(), "应有 1 次工具决策请求 + 1 次最终回答请求");
            } finally {
                PLANNER_COUNT.remove();
            }
        }
    }

    @Test
    void k20_unregisteredToolRejectedBeforeExecution_noNpe() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("deleteAllData"));
            RecordingTools tools = new RecordingTools();
            PLANNER_COUNT.set(new int[] {0});
            try {
                ToolRejected e = assertThrows(
                        ToolRejected.class,
                        () -> agent(openAi(server.baseUrl()), 5, tools).handle("删除全部"));
                assertEquals("TOOL_NOT_FOUND", e.reason);
                assertEquals(0, tools.orgBriefRuns.get());
                assertEquals(0, tools.generateCarePlanRuns.get());
                assertEquals(1, PLANNER_COUNT.get()[0], "模型请求已发出并计入，拦截发生在响应校验阶段");
            } finally {
                PLANNER_COUNT.remove();
            }
        }
    }

    @Test
    void k20_registeredButUnauthorizedRejectedBeforeExecution_noNpe() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("generateCarePlan"));
            RecordingTools tools = new RecordingTools();
            PLANNER_COUNT.set(new int[] {0});
            try {
                ToolRejected e = assertThrows(
                        ToolRejected.class,
                        () -> agent(openAi(server.baseUrl()), 5, tools).handle("生成方案"));
                assertEquals("TOOL_NOT_ALLOWED", e.reason);
                assertEquals(0, tools.generateCarePlanRuns.get(), "未授权工具不得真正执行");
                assertEquals(1, PLANNER_COUNT.get()[0]);
                assertInstanceOf(ToolRejected.class, e);
            } finally {
                PLANNER_COUNT.remove();
            }
        }
    }

    @Test
    void k20_multiToolSequentialOrderOnCallerThread() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            server.nextToolCalls.set(List.of("orgBrief", "patientContext"));
            RecordingTools tools = new RecordingTools();
            PLANNER_COUNT.set(new int[] {0});
            try {
                String out = agent(openAi(server.baseUrl()), 5, tools).handle("加载上下文").content();
                assertEquals("done", out);
                assertEquals(1, tools.orgBriefRuns.get());
                assertEquals(1, tools.patientContextRuns.get());
                String t = Thread.currentThread().getName();
                assertEquals(List.of("orgBrief@" + t, "patientContext@" + t), tools.order);
                assertEquals(2, PLANNER_COUNT.get()[0]);
                assertTrue(server.bodies.stream().anyMatch(b -> b.contains("tool_call_id")));
            } finally {
                PLANNER_COUNT.remove();
            }
        }
    }

    @Test
    void k20_budgetStopsFurtherPlannerRequests_toolsFromLastAllowedStillRun() throws Exception {
        try (OpenAiCompatibleMockServer server = new OpenAiCompatibleMockServer()) {
            // 只要请求带 tools，就始终返回 tool_calls（即使已有 tool_call_id），模拟停不下来的 Planner
            AtomicInteger callIds = new AtomicInteger();
            server.customJson = body -> {
                if (body.contains("\"tools\"")) {
                    String id = "c" + callIds.incrementAndGet();
                    return "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{"
                            + "\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":["
                            + "{\"id\":\""
                            + id
                            + "\",\"type\":\"function\",\"function\":{\"name\":\"orgBrief\",\"arguments\":\"{}\"}}]}"
                            + ",\"finish_reason\":\"tool_calls\"}],\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
                }
                return "{\"id\":\"x\",\"object\":\"chat.completion\",\"created\":1,\"model\":\"m\",\"choices\":[{"
                        + "\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"done\"},\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1,\"total_tokens\":2}}";
            };
            RecordingTools tools = new RecordingTools();
            PLANNER_COUNT.set(new int[] {0});
            try {
                assertThrows(
                        BudgetExceeded.class,
                        () -> agent(openAi(server.baseUrl()), 3, tools).handle("循环"));
                // 与设计 R17a / K17a 一致：上限 3 次请求时，第 4 次发出前拦截；已执行工具 = 3
                assertEquals(3, tools.orgBriefRuns.get());
                assertEquals(3, PLANNER_COUNT.get()[0]);
            } finally {
                PLANNER_COUNT.remove();
            }
        }
    }
}
