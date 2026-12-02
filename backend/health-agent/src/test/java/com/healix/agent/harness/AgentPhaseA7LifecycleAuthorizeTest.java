package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** A7：原子启动授权与 CLIENT_GONE / SSE_TIMEOUT 协调。 */
class AgentPhaseA7LifecycleAuthorizeTest {

    @Test
    void authorizeThenClientGone_allowsCompletionSemantics() {
        AgentExecutionContext ctx = open();
        assertNull(ctx.tryAuthorizeStart());
        assertTrue(ctx.markClientGone("CLIENT_GONE"));
        assertEquals("CLIENT_GONE", ctx.clientCloseReasonValue());
        // 已授权的操作不撤销；后续新授权拒绝
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void clientGoneThenAuthorize_rejects() {
        AgentExecutionContext ctx = open();
        assertTrue(ctx.markClientGone("CLIENT_GONE"));
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void sseTimeoutReasonDistinctFromDeadline() {
        AgentExecutionContext ctx = open();
        assertTrue(ctx.markClientGone("SSE_TIMEOUT"));
        assertEquals("SSE_TIMEOUT", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.tryAuthorizeStart());
        assertFalse(ctx.isPastDeadline());
        ctx.close(AgentAbortReason.SSE_TIMEOUT, null);
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.abortReason());
    }

    @Test
    void markClientGoneIdempotent_firstReasonWins() {
        AgentExecutionContext ctx = open();
        assertTrue(ctx.markClientGone("SSE_TIMEOUT"));
        assertFalse(ctx.markClientGone("CLIENT_GONE"));
        assertEquals("SSE_TIMEOUT", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void completedReasonDoesNotMarkClientGone() {
        AgentExecutionContext ctx = open();
        assertFalse(ctx.markClientGone("COMPLETED"));
        assertNull(ctx.tryAuthorizeStart());
        assertNull(ctx.clientCloseReasonValue());
        ctx.closeCompleted();
    }

    @Test
    void concurrentAuthorizeVersusClose_noBypass() throws Exception {
        AgentExecutionContext ctx = open();
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads + 1);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger grants = new AtomicInteger();
        AtomicInteger rejects = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    AgentAbortReason r = ctx.tryAuthorizeStart();
                    if (r == null) {
                        grants.incrementAndGet();
                    } else {
                        rejects.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }));
        }
        futures.add(pool.submit(() -> {
            try {
                start.await(5, TimeUnit.SECONDS);
                ctx.markClientGone("CLIENT_GONE");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        start.countDown();
        for (Future<?> f : futures) {
            f.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        // 关闭后的后续授权必须拒绝；关闭前取得的许可总数 + 拒绝数 = threads
        assertEquals(threads, grants.get() + rejects.get());
        assertNotNull(ctx.tryAuthorizeStart());
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void clientGoneGuardFalse_stillObservesButDoesNotReject() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(false)
                .sessionId("S"));
        assertTrue(ctx.markClientGone("CLIENT_GONE"));
        assertTrue(ctx.isClientGone());
        assertNull(ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    private static AgentExecutionContext open() {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .sessionId("S"));
    }
}
