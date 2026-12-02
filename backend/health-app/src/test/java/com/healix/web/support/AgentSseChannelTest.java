package com.healix.web.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.core.agent.enums.AgentTypeEnum;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A7 H13：SseChannel closeReason 与 execution 绑定。 */
class AgentSseChannelTest {

    @Test
    void timeoutRecordsSseTimeout_idempotentAgainstCompletion() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        assertTrue(channel.markClosed("SSE_TIMEOUT"));
        assertFalse(channel.markClosed("CLIENT_GONE"));
        assertEquals("SSE_TIMEOUT", channel.closeReasonValue());
        assertTrue(channel.isAbortiveClosed());
    }

    @Test
    void serverCompletedDoesNotMarkAbortive() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        channel.markServerCompleted();
        assertTrue(channel.markClosed("COMPLETED"));
        assertEquals("COMPLETED", channel.closeReasonValue());
        assertFalse(channel.isAbortiveClosed());
    }

    @Test
    void bindExecutionPushesClientGone() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .clientGoneSignal(channel.abortiveClosed())
                .clientCloseReason(channel.closeReason())
                .sessionId("S"));
        channel.bindExecution(ctx.executionId());
        assertTrue(channel.markClosed("CLIENT_GONE"));
        assertTrue(ctx.isClientGone());
        assertEquals("CLIENT_GONE", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void lifecycleTimeoutDistinctFromClientGone() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseLifecycle life = AgentSseSupport.SseChannel.lifecycleOnly(emitter);
        assertTrue(life.markClosed("SSE_TIMEOUT"));
        assertFalse(life.markClosed("CLIENT_GONE"));
        assertEquals("SSE_TIMEOUT", life.closeReasonValue());
        assertTrue(life.isAbortiveClosed());
    }

    @Test
    void normalCompletionSignalNotAbortiveForContext() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient(false))
                .clientGoneGuard(true)
                .clientGoneSignal(channel.abortiveClosed())
                .clientCloseReason(channel.closeReason())
                .sessionId("S"));
        channel.bindExecution(ctx.executionId());
        channel.markServerCompleted();
        channel.markClosed("COMPLETED");
        assertFalse(ctx.isClientGone());
        assertNull(ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void closeBeforeBindExecution_stillPushesToContext() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        assertTrue(channel.markClosed("CLIENT_GONE"));
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .clientGoneSignal(channel.abortiveClosed())
                .clientCloseReason(channel.closeReason())
                .sessionId("S-late"));
        channel.bindExecution(ctx.executionId());
        assertTrue(ctx.isClientGone());
        assertEquals("CLIENT_GONE", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.CLIENT_GONE, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void timeoutBeforeBind_preservesSseTimeout() {
        SseEmitter emitter = new SseEmitter(1000L);
        AgentSseSupport.SseChannel channel =
                AgentSseSupport.sseChannel(emitter, new MockHttpServletResponse());
        assertTrue(channel.markClosed("SSE_TIMEOUT"));
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .clientGoneSignal(channel.abortiveClosed())
                .clientCloseReason(channel.closeReason())
                .sessionId("S-to"));
        channel.bindExecution(ctx.executionId());
        assertEquals("SSE_TIMEOUT", ctx.clientCloseReasonValue());
        assertEquals(AgentAbortReason.SSE_TIMEOUT, ctx.tryAuthorizeStart());
        ctx.closeCompleted();
    }

    @Test
    void twoChannelsDoNotCrossTalkAcrossExecutions() {
        SseEmitter e1 = new SseEmitter(1000L);
        SseEmitter e2 = new SseEmitter(1000L);
        AgentSseSupport.SseChannel c1 = AgentSseSupport.sseChannel(e1, new MockHttpServletResponse());
        AgentSseSupport.SseChannel c2 = AgentSseSupport.sseChannel(e2, new MockHttpServletResponse());
        AgentExecutionContext ctx1 = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .clientGoneSignal(c1.abortiveClosed())
                .clientCloseReason(c1.closeReason())
                .sessionId("S1"));
        AgentExecutionContext ctx2 = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .clientGoneGuard(true)
                .clientGoneSignal(c2.abortiveClosed())
                .clientCloseReason(c2.closeReason())
                .sessionId("S2"));
        c1.bindExecution(ctx1.executionId());
        c2.bindExecution(ctx2.executionId());
        assertTrue(c1.markClosed("CLIENT_GONE"));
        assertTrue(ctx1.isClientGone());
        assertFalse(ctx2.isClientGone());
        assertNull(ctx2.tryAuthorizeStart());
        ctx1.closeCompleted();
        ctx2.closeCompleted();
    }
}
