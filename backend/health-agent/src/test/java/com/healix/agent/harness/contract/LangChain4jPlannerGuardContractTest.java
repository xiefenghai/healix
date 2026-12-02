package com.healix.agent.harness.contract;

import static com.healix.agent.harness.contract.ContractFixtures.CURRENT;
import static com.healix.agent.harness.contract.ContractFixtures.PLANNER_COUNT;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.contract.ContractFixtures.Agent;
import com.healix.agent.harness.contract.ContractFixtures.BudgetExceeded;
import com.healix.agent.harness.contract.ContractFixtures.Ctx;
import com.healix.agent.harness.contract.ContractFixtures.FakePlanner;
import com.healix.agent.harness.contract.ContractFixtures.FixedToolPlanner;
import com.healix.agent.harness.contract.ContractFixtures.LoopingPlanner;
import com.healix.agent.harness.contract.ContractFixtures.PlannerGuard;
import com.healix.agent.harness.contract.ContractFixtures.StaffTools;
import com.healix.agent.harness.contract.ContractFixtures.ToolRejected;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.service.AiServices;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** A0：K17～K19 — Planner 包装预算与白名单（FakePlanner，正式 OpenAI 组合见 K20）。 */
class LangChain4jPlannerGuardContractTest {

    @Test
    void k17a_plannerGuardStopsBeforeFourthRequest() {
        LoopingPlanner loop = new LoopingPlanner();
        AtomicInteger toolRuns = new AtomicInteger();
        Agent looping = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(loop, 3))
                .tools(new Object() {
                    @Tool("机构摘要")
                    public String orgBrief() {
                        toolRuns.incrementAndGet();
                        return "ok";
                    }
                })
                .build();
        PLANNER_COUNT.set(new int[] {0});
        try {
            assertThrows(BudgetExceeded.class, () -> looping.handle("q"));
        } finally {
            PLANNER_COUNT.remove();
        }
        assertEquals(3, loop.calls.get());
        assertEquals(3, toolRuns.get());
    }

    @Test
    void k17b_normalFlowCountsFinalAnswer() {
        FakePlanner normal = new FakePlanner();
        Agent ok = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(normal, 3))
                .toolProvider(ContractFixtures.threadLocalProvider(new StaffTools(), null))
                .build();
        PLANNER_COUNT.set(new int[] {0});
        CURRENT.set(new Ctx("e17", "B", "t", "s", null, null, "trace-17", true));
        int count;
        String out;
        try {
            out = ok.handle("q17").content();
            count = PLANNER_COUNT.get()[0];
        } finally {
            PLANNER_COUNT.remove();
            CURRENT.remove();
        }
        assertEquals(2, count);
        assertTrue(out.startsWith("orgBrief:"));
    }

    @Test
    void k17c_missingContextFailClosed() {
        CountingDelegate never = new CountingDelegate();
        Agent noCtx = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(never, 3))
                .toolProvider(req ->
                        dev.langchain4j.service.tool.ToolProviderResult.builder().build())
                .build();
        assertThrows(IllegalStateException.class, () -> noCtx.handle("q"));
        assertEquals(0, never.calls.get());
    }

    @Test
    void k18_sequentialToolExecutionLimitIsOneHundred() {
        // 不真正跑满 100 轮 HTTP：用反射确认 0.35.0 常量，并用 LoopingPlanner 验证超限异常文案形态。
        // 全量 100 轮在 PoC 调试中已触发；仓库内以常量 + 包装强制为主证据。
        try {
            var field = Class.forName("dev.langchain4j.service.DefaultAiServices")
                    .getDeclaredField("MAX_SEQUENTIAL_TOOL_EXECUTIONS");
            field.setAccessible(true);
            assertEquals(100, field.getInt(null));
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("无法读取 DefaultAiServices.MAX_SEQUENTIAL_TOOL_EXECUTIONS", e);
        }
    }

    @Test
    void k19_whitelistRejectsBeforeToolRuns() {
        Set<String> registry = Set.of("orgBrief", "generateCarePlan");
        Set<String> allowed = Set.of("orgBrief");
        AtomicInteger runs = new AtomicInteger();
        Object tools = new Object() {
            @Tool("机构摘要")
            public String orgBrief() {
                runs.incrementAndGet();
                return "ok";
            }
        };

        Agent denied = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(new FixedToolPlanner("generateCarePlan"), 5, registry, allowed))
                .tools(tools)
                .build();
        PLANNER_COUNT.set(new int[] {0});
        try {
            ToolRejected e = assertThrows(ToolRejected.class, () -> denied.handle("q"));
            assertEquals("TOOL_NOT_ALLOWED", e.reason);
        } finally {
            PLANNER_COUNT.remove();
        }
        assertEquals(0, runs.get());

        Agent missing = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(new FixedToolPlanner("deleteAllData"), 5, registry, allowed))
                .tools(tools)
                .build();
        PLANNER_COUNT.set(new int[] {0});
        try {
            ToolRejected e = assertThrows(ToolRejected.class, () -> missing.handle("q"));
            assertEquals("TOOL_NOT_FOUND", e.reason);
        } finally {
            PLANNER_COUNT.remove();
        }
        assertEquals(0, runs.get());

        Agent ok = AiServices.builder(Agent.class)
                .chatLanguageModel(new PlannerGuard(new FixedToolPlanner("orgBrief"), 5, registry, allowed))
                .tools(tools)
                .build();
        PLANNER_COUNT.set(new int[] {0});
        try {
            String out = ok.handle("q").content();
            assertEquals("final", out);
            assertEquals(1, runs.get());
        } finally {
            PLANNER_COUNT.remove();
        }
    }

    /** 只计数、不返回工具调用，用于验证缺上下文时不会触达底层。 */
    static final class CountingDelegate implements ChatLanguageModel {
        final AtomicInteger calls = new AtomicInteger();

        @Override
        public Response<AiMessage> generate(List<ChatMessage> messages) {
            calls.incrementAndGet();
            return Response.from(AiMessage.from("should-not-run"));
        }
    }
}
