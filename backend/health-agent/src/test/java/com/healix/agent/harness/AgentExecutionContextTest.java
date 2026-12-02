package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class AgentExecutionContextTest {

    @AfterEach
    void cleanup() {
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
        MDC.clear();
    }

    @Test
    void openBindsMdcAndRegistry_closeUnbinds() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("t1")
                .staffId("s1")
                .sessionId("S1")
                .peopleId("p1"));
        assertEquals(ctx, AgentExecutionContext.current());
        assertEquals(ctx, AgentExecutionContext.find(ctx.executionId()));
        assertEquals(ctx.traceId(), MDC.get(AgentExecutionContext.MDC_TRACE_ID));
        assertEquals(ctx.executionId(), MDC.get(AgentExecutionContext.MDC_EXECUTION_ID));
        assertEquals(1, AgentExecutionContext.registrySize());

        ctx.closeCompleted();
        assertNull(AgentExecutionContext.current());
        assertNull(AgentExecutionContext.find(ctx.executionId()));
        assertNull(MDC.get(AgentExecutionContext.MDC_TRACE_ID));
        assertEquals(0, AgentExecutionContext.registrySize());
        assertTrue(ctx.isClosed());
    }

    @Test
    void closeOnExceptionStillClearsThreadLocalAndMdc() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .accountId("a1")
                .peopleId("p1")
                .sessionId("S2"));
        try {
            throw new IllegalStateException("boom");
        } catch (IllegalStateException e) {
            ctx.close(AgentAbortReason.FAILED, e.getClass().getSimpleName());
        }
        assertNull(AgentExecutionContext.current());
        assertNull(MDC.get(AgentExecutionContext.MDC_TRACE_ID));
        assertEquals(0, AgentExecutionContext.registrySize());
    }

    @Test
    void concurrentExecutionsDoNotCrossTalkOnThreadLocalOrRegistry() throws Exception {
        int n = 32;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger mismatches = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                try {
                    start.await(5, TimeUnit.SECONDS);
                    boolean b = idx % 2 == 0;
                    AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                            .agentType(b ? AgentTypeEnum.CARE_COPILOT.name() : AgentTypeEnum.PATIENT.name())
                            .budget(b ? AgentExecutionBudget.forCareCopilot() : AgentExecutionBudget.forPatient())
                            .tenantId("t-" + idx)
                            .staffId(b ? "staff-" + idx : null)
                            .accountId(b ? null : "acc-" + idx)
                            .peopleId("people-" + idx)
                            .sessionId("sess-" + idx));
                    try {
                        if (AgentExecutionContext.current() != ctx) {
                            mismatches.incrementAndGet();
                        }
                        if (!ctx.executionId().equals(MDC.get(AgentExecutionContext.MDC_EXECUTION_ID))) {
                            mismatches.incrementAndGet();
                        }
                        if (AgentExecutionContext.find(ctx.executionId()) != ctx) {
                            mismatches.incrementAndGet();
                        }
                        ctx.notePlannerRequest();
                        ctx.beginToolCall("orgBrief", "DIRECT", "READ_ONLY", 1);
                        Thread.sleep(1);
                        if (!ctx.traceId().equals(MDC.get(AgentExecutionContext.MDC_TRACE_ID))) {
                            mismatches.incrementAndGet();
                        }
                    } finally {
                        ctx.closeCompleted();
                    }
                    if (AgentExecutionContext.current() != null) {
                        mismatches.incrementAndGet();
                    }
                } catch (Exception e) {
                    mismatches.incrementAndGet();
                }
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(30, TimeUnit.SECONDS);
        }
        pool.shutdown();
        assertEquals(0, mismatches.get());
        assertEquals(0, AgentExecutionContext.registrySize());
    }

    @Test
    void modelToolAndLifecycleEventsShareSameExecutionIds() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .sessionId("S3")
                .staffId("s")
                .tenantId("t"));

        String execId = ctx.executionId();
        String traceId = ctx.traceId();

        ctx.notePlannerRequest();
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 3);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 12, 10, 5, "TOOL_EXECUTION");

        ctx.pushSource(AgentModelSource.TOOL_LLM_TEXT);
        try {
            ctx.noteNestedTextLlm();
            ctx.recordModelRequest(AgentModelSource.TOOL_LLM_TEXT, "deepseek-chat", null);
            ctx.recordModelResponse(AgentModelSource.TOOL_LLM_TEXT, "deepseek-chat", 20, 8, 4, "STOP");
        } finally {
            ctx.popSource();
        }

        AgentExecutionContext.ToolCallSpan span = ctx.beginToolCall("generateCarePlan", "MODEL", "DRAFT_WRITE", 1);
        ctx.incrementToolCalls();
        ctx.completeToolCall(span, "OK", 100, 1, 0, null, false);

        assertEquals(execId, ctx.executionId());
        assertEquals(traceId, ctx.traceId());
        assertEquals(1, ctx.plannerRequests());
        assertEquals(1, ctx.nestedLlmRequests());
        assertEquals(0, ctx.visionRequests());
        assertEquals(2, ctx.totalModelRequests());
        assertEquals(1, ctx.toolCalls());
        assertNotEquals(AgentModelSource.AGENT_PLANNER, ctx.currentSource());

        ctx.close(AgentAbortReason.DEADLINE, null);
        assertEquals(AgentAbortReason.DEADLINE, ctx.abortReason());
    }

    @Test
    void distinguishesCompletionReasons_clientGoneDeadlineFailed() {
        AtomicReference<Boolean> gone = new AtomicReference<>(false);
        AtomicReference<String> reason = new AtomicReference<>(null);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 50L, 6, 4, 12, true))
                .clientGoneSignal(gone::get)
                .clientCloseReason(reason::get)
                .sessionId("S4"));

        gone.set(true);
        reason.set("SSE_TIMEOUT");
        assertTrue(ctx.isClientGone());
        assertEquals("SSE_TIMEOUT", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.abortReason());
        ctx.close(AgentAbortReason.COMPLETED, null);
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.abortReason());

        AgentExecutionContext ctx2 = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .sessionId("S5"));
        ctx2.markAbortReason(AgentAbortReason.CLIENT_GONE);
        ctx2.close(AgentAbortReason.CLIENT_GONE, null);
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx2.abortReason());

        AgentExecutionContext ctx3 = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(new AgentExecutionBudget(1, 1, 1, 1L, 0, 0, 1, true))
                .sessionId("S6"));
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        assertTrue(ctx3.isPastDeadline());
        ctx3.close(AgentAbortReason.DEADLINE, null);
        assertEquals(AgentAbortReason.DEADLINE, ctx3.abortReason());
    }

    @Test
    void requireFailsClosedWhenMissing() {
        assertNull(AgentExecutionContext.current());
        AgentExecutionAbortedException ex =
                assertThrows(AgentExecutionAbortedException.class, AgentExecutionContext::require);
        assertEquals(AgentAbortReason.CONTEXT_MISSING, ex.reason());
    }

    @Test
    void toolCallSpanCarriesTimingAndStatusFields() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .sessionId("S7"));
        long before = System.currentTimeMillis();
        AgentExecutionContext.ToolCallSpan span = ctx.beginToolCall("ocrLab", "MODEL", "TEMPORARY_WRITE", 1);
        assertNotNull(span);
        assertEquals("ocrLab", span.toolCode());
        assertTrue(span.startedAtMs() >= before);
        ctx.completeToolCall(span, "FAILED", 0, 0, 1, "BusinessException", true);
        ctx.close(AgentAbortReason.FAILED, "BusinessException");
        assertTrue(ctx.isClosed());
        assertEquals(0, AgentExecutionContext.registrySize());
    }

    @Test
    void toolSnapshotIsSetOnceAndStaysImmutable() {
        AgentExecutionContext ctx = openPatient();
        Set<String> incoming = new HashSet<>();
        incoming.add("listCapabilities");
        ctx.replaceAllowedTools(incoming, Set.of("listCapabilities", "getPlanAndGoals"));
        incoming.add("orgBrief");
        assertEquals(Set.of("listCapabilities"), ctx.allowedTools());
        assertEquals(Set.of("listCapabilities", "getPlanAndGoals"), ctx.allowedDirect());
        assertThrows(UnsupportedOperationException.class, () -> ctx.allowedTools().add("extra"));
        assertThrows(UnsupportedOperationException.class, () -> ctx.allowedDirect().add("extra"));
        assertThrows(IllegalStateException.class, () -> ctx.replaceAllowedTools(Set.of("other"), Set.of("other")));
        assertEquals(Set.of("listCapabilities"), ctx.allowedTools());
        ctx.closeCompleted();
        assertThrows(IllegalStateException.class, () -> ctx.replaceAllowedTools(Set.of("again"), Set.of("again")));
    }

    @Test
    void concurrentSnapshotWritesPublishOneCompletePair() throws Exception {
        AgentExecutionContext ctx = openPatient();
        int n = 16;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger success = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String code = "tool-" + i;
            futures.add(pool.submit(() -> {
                start.await();
                try {
                    ctx.replaceAllowedTools(Set.of(code), Set.of(code, code + "-direct"));
                    success.incrementAndGet();
                } catch (IllegalStateException expected) {
                    // 只有一次成功
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> future : futures) {
            future.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        assertEquals(1, success.get());
        assertEquals(1, ctx.allowedTools().size());
        String chosen = ctx.allowedTools().iterator().next();
        assertEquals(Set.of(chosen, chosen + "-direct"), ctx.allowedDirect());
        ctx.closeCompleted();
    }

    private static AgentExecutionContext openPatient() {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .accountId("a1")
                .peopleId("p1")
                .sessionId("S-snap"));
    }

    @Test
    void redactRemovesPhoneAndSecrets() {
        assertTrue(AgentExecutionLog.redact("联系我 13812345678").contains("REDACTED_PHONE"));
        assertEquals("[REDACTED]", AgentExecutionLog.redact("jdbc://secret-host"));
        assertEquals("[REDACTED]", AgentExecutionLog.redact("请配置 API Key"));
    }
}
