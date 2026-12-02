package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * A8：补齐 A7 终审 WARN——授权后×预算/去重、已授权不二次取消、Planner 预算交互。
 * 全部经真实 {@link AgentToolInvoker} / {@link PlannerChatModelGuard}。
 */
class AgentPhaseA8LifecycleBudgetDedupeTest {

    static final class Probe {
        final AtomicInteger runs = new AtomicInteger();
        final AtomicInteger sameRuns = new AtomicInteger();
        final CountDownLatch started = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);

        @AgentToolMeta(
                toolCode = "probeOk",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeOk() {
            runs.incrementAndGet();
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "OK";
        }

        @AgentToolMeta(
                toolCode = "probeSame",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN)
        public String probeSame() {
            sameRuns.incrementAndGet();
            return "SAME-OK";
        }

        @AgentToolMeta(
                toolCode = "probeModel",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @Tool("probe model")
        public String probeModel() {
            runs.incrementAndGet();
            return "MODEL-OK";
        }
    }

    @Test
    void authorizedInFlight_survivesClientGone_thenNewStartsRejected() throws Exception {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AtomicReference<String> execId = new AtomicReference<>();
        CountDownLatch ready = new CountDownLatch(1);
        AtomicInteger toolCalls = new AtomicInteger();
        AtomicReference<Throwable> err = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            AgentExecutionContext c = open(true, 4);
            c.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
            execId.set(c.executionId());
            ready.countDown();
            try {
                assertEquals("OK", invoker.invokeDirect("probeOk"));
                toolCalls.set(c.toolCalls());
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
            } catch (Throwable t) {
                err.set(t);
            } finally {
                c.closeCompleted();
            }
        });
        worker.start();
        assertTrue(ready.await(5, TimeUnit.SECONDS));
        assertTrue(probe.started.await(5, TimeUnit.SECONDS));
        AgentExecutionContext found = AgentExecutionContext.find(execId.get());
        assertTrue(found != null && found.markClientGone("CLIENT_GONE"));
        probe.release.countDown();
        worker.join(5000);
        assertNull(err.get());
        assertEquals(1, probe.runs.get());
        assertEquals(1, toolCalls.get());
    }

    @Test
    void afterGone_newToolRejected_withoutToolCalls() {
        Probe probe = new Probe();
        probe.release.countDown();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = open(true, 4);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        ctx.markClientGone("CLIENT_GONE");
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.CLIENT_GONE, aborted.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void authorizeOk_budgetReject_noExecute_noToolCalls() {
        Probe probe = new Probe();
        probe.release.countDown();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = open(true, 0);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertNull(ctx.tryAuthorizeStart());
        AgentExecutionAbortedException budget = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_CALLS, budget.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void sameTurnDedupe_noExtraBudget_andGoneBlocksCacheBypass() {
        Probe probe = new Probe();
        probe.release.countDown();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = open(true, 4);
        ctx.replaceAllowedTools(Set.of("probeSame"), Set.of("probeSame"));
        assertEquals("SAME-OK", invoker.invokeDirect("probeSame"));
        assertEquals("SAME-OK", invoker.invokeDirect("probeSame"));
        assertEquals(1, probe.sameRuns.get());
        assertEquals(1, ctx.toolCalls());
        assertEquals(1, ctx.dedupeHits());
        ctx.markClientGone("SSE_TIMEOUT");
        // 去重缓存不得绕过生命周期授权
        assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeSame"));
        assertEquals(1, probe.sameRuns.get());
        assertEquals(1, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void deadlineRejectsModel_toolCallIdPath_noExecute() {
        Probe probe = new Probe();
        probe.release.countDown();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, true))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("S")
                .startedAtMs(System.currentTimeMillis() - 50L));
        ctx.replaceAllowedTools(Set.of("probeModel"), Set.of("probeOk"));
        ToolExecutionRequest req =
                ToolExecutionRequest.builder().id("tc-99").name("probeModel").arguments("{}").build();
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeFromModel(req, ctx.executionId()));
        assertEquals(AgentAbortReason.DEADLINE, aborted.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void plannerBudgetAndLifecycleReject_beforeDelegate() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel recording = new ChatLanguageModel() {
            @Override
            public Response<AiMessage> generate(List<ChatMessage> messages) {
                calls.incrementAndGet();
                return Response.from(AiMessage.from("x"));
            }
        };
        PlannerChatModelGuard guard = new PlannerChatModelGuard(recording, AgentToolRegistry.of(List.of()));

        AgentExecutionContext late = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, true))
                .clientGoneGuard(true)
                .startedAtMs(System.currentTimeMillis() - 50L)
                .sessionId("S-late"));
        assertEquals(
                AgentAbortReason.DEADLINE,
                assertThrows(
                                AgentExecutionAbortedException.class,
                                () -> guard.generate(List.of(UserMessage.from("hi"))))
                        .reason());
        assertEquals(0, late.plannerRequests());
        late.closeCompleted();

        AgentExecutionContext gone = open(true, 4);
        gone.markClientGone("CLIENT_GONE");
        assertEquals(
                AgentAbortReason.CLIENT_GONE,
                assertThrows(
                                AgentExecutionAbortedException.class,
                                () -> guard.generate(List.of(UserMessage.from("a"))))
                        .reason());
        gone.closeCompleted();

        AgentExecutionContext timeout = open(true, 4);
        timeout.markClientGone("SSE_TIMEOUT");
        assertEquals(
                AgentAbortReason.SSE_TIMEOUT,
                assertThrows(
                                AgentExecutionAbortedException.class,
                                () -> guard.generate(List.of(UserMessage.from("b"))))
                        .reason());
        timeout.closeCompleted();
        assertEquals(0, calls.get());
    }

    private static AgentExecutionContext open(boolean enforce, int maxToolCalls) {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, maxToolCalls, 100_000L, 6, 4, 12, enforce))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("S"));
    }

    private static AgentToolInvoker invoker(Probe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(Probe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }
}
