package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/** A7：DIRECT / MODEL / PLANNER 断开拦截与已启动完成。 */
class AgentPhaseA7InvokerAndPlannerTest {

    static final class Probe {
        final AtomicInteger runs = new AtomicInteger();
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
    }

    static final class ModelProbe {
        final AtomicInteger runs = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "probeModel",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        @dev.langchain4j.agent.tool.Tool("probe model")
        public String probeModel() {
            runs.incrementAndGet();
            return "OK";
        }
    }

    @Test
    void directRejectsAfterClientGone_withoutToolCalls() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AgentExecutionContext ctx = openDirect(probe);
        ctx.markClientGone("CLIENT_GONE");
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.CLIENT_GONE, aborted.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        assertTrue(ctx.rejectedCalls() >= 1);
        ctx.closeCompleted();
    }

    @Test
    void modelRejectsAfterSseTimeout_withoutToolCalls() {
        ModelProbe probe = new ModelProbe();
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(ModelProbe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        AgentToolInvoker invoker = AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("S"));
        ctx.replaceAllowedTools(Set.of("probeModel"), Set.of());
        ctx.markClientGone("SSE_TIMEOUT");
        ToolExecutionRequest req =
                ToolExecutionRequest.builder().id("t1").name("probeModel").arguments("{}").build();
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeFromModel(req, ctx.executionId()));
        assertEquals(AgentAbortReason.SSE_TIMEOUT, aborted.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void startedToolCompletesAfterClientGone() {
        Probe probe = new Probe();
        probe.release.countDown();
        AgentToolInvoker invoker = invokerFor(probe);
        AgentExecutionContext ctx = openDirect(probe);
        assertEquals("OK", invoker.invokeDirect("probeOk"));
        assertEquals(1, ctx.toolCalls());
        ctx.markClientGone("CLIENT_GONE");
        assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(1, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void startedToolFinishesWhenGoneMidFlight() throws Exception {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AtomicReference<String> execId = new AtomicReference<>();
        CountDownLatch opened = new CountDownLatch(1);
        AtomicReference<Throwable> workerError = new AtomicReference<>();
        Thread t = new Thread(() -> {
            AgentExecutionContext ctx = openDirect(probe);
            execId.set(ctx.executionId());
            opened.countDown();
            try {
                assertEquals("OK", invoker.invokeDirect("probeOk"));
                assertEquals(1, ctx.toolCalls());
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
                assertEquals(1, ctx.toolCalls());
            } catch (Throwable ex) {
                workerError.set(ex);
            } finally {
                ctx.closeCompleted();
            }
        });
        t.start();
        assertTrue(opened.await(5, TimeUnit.SECONDS));
        assertTrue(probe.started.await(5, TimeUnit.SECONDS));
        AgentExecutionContext found = AgentExecutionContext.find(execId.get());
        assertTrue(found != null && found.markClientGone("CLIENT_GONE"));
        probe.release.countDown();
        t.join(5000);
        assertEquals(null, workerError.get());
        assertEquals(1, probe.runs.get());
    }

    @Test
    void plannerRejectsBeforeDelegate_onClientGone() {
        AtomicBoolean called = new AtomicBoolean(false);
        ChatLanguageModel delegate = recording(called, null, null, null);
        PlannerChatModelGuard guard = new PlannerChatModelGuard(delegate, emptyRegistry());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(true))
                .clientGoneGuard(true)
                .sessionId("S"));
        ctx.markClientGone("CLIENT_GONE");
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class,
                () -> guard.generate(List.of(UserMessage.from("hi"))));
        assertEquals(AgentAbortReason.CLIENT_GONE, aborted.reason());
        assertFalse(called.get());
        assertEquals(0, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    @Test
    void plannerRejectsSseTimeoutAndDeadlineSeparately() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel delegate = recording(null, calls, null, null);
        PlannerChatModelGuard guard = new PlannerChatModelGuard(delegate, emptyRegistry());

        AgentExecutionContext timeoutCtx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(true))
                .clientGoneGuard(true)
                .sessionId("S1"));
        timeoutCtx.markClientGone("SSE_TIMEOUT");
        AgentExecutionAbortedException t = assertThrows(
                AgentExecutionAbortedException.class,
                () -> guard.generate(List.of(UserMessage.from("hi"))));
        assertEquals(AgentAbortReason.SSE_TIMEOUT, t.reason());
        assertEquals(0, timeoutCtx.plannerRequests());
        timeoutCtx.closeCompleted();

        AgentExecutionContext deadlineCtx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, true))
                .clientGoneGuard(true)
                .startedAtMs(System.currentTimeMillis() - 50L)
                .sessionId("S2"));
        AgentExecutionAbortedException d = assertThrows(
                AgentExecutionAbortedException.class,
                () -> guard.generate(List.of(UserMessage.from("hi"))));
        assertEquals(AgentAbortReason.DEADLINE, d.reason());
        assertEquals(0, deadlineCtx.plannerRequests());
        deadlineCtx.closeCompleted();
        assertEquals(0, calls.get());
    }

    @Test
    void plannerInFlightNotForceInterrupted() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel delegate = recording(null, calls, entered, release);
        PlannerChatModelGuard guard = new PlannerChatModelGuard(delegate, emptyRegistry());
        AtomicReference<String> execId = new AtomicReference<>();
        CountDownLatch opened = new CountDownLatch(1);
        AtomicReference<Throwable> workerError = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                    .agentType(AgentTypeEnum.CARE_COPILOT.name())
                    .budget(AgentExecutionBudget.forCareCopilot(true))
                    .clientGoneGuard(true)
                    .sessionId("S"));
            execId.set(ctx.executionId());
            opened.countDown();
            try {
                guard.generate(List.of(UserMessage.from("hi")));
                assertEquals(1, ctx.plannerRequests());
                assertThrows(
                        AgentExecutionAbortedException.class,
                        () -> guard.generate(List.of(UserMessage.from("again"))));
                assertEquals(1, ctx.plannerRequests());
            } catch (Throwable t) {
                workerError.set(t);
            } finally {
                ctx.closeCompleted();
            }
        });
        worker.start();
        assertTrue(opened.await(5, TimeUnit.SECONDS));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        AgentExecutionContext found = AgentExecutionContext.find(execId.get());
        assertTrue(found != null && found.markClientGone("CLIENT_GONE"));
        release.countDown();
        worker.join(5000);
        assertEquals(null, workerError.get());
        assertEquals(1, calls.get());
    }

    private static AgentExecutionContext openDirect(Probe probe) {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .peopleId("p1")
                .sessionId("S"));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        return ctx;
    }

    private static AgentToolInvoker invokerFor(Probe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(Probe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }

    private static AgentToolRegistry emptyRegistry() {
        return AgentToolRegistry.of(List.of());
    }

    private static ChatLanguageModel recording(
            AtomicBoolean called, AtomicInteger calls, CountDownLatch entered, CountDownLatch release) {
        return new ChatLanguageModel() {
            @Override
            public Response<AiMessage> generate(List<ChatMessage> messages) {
                if (called != null) {
                    called.set(true);
                }
                if (calls != null) {
                    calls.incrementAndGet();
                }
                if (entered != null) {
                    entered.countDown();
                }
                if (release != null) {
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return Response.from(AiMessage.from("x"));
            }
        };
    }

}
