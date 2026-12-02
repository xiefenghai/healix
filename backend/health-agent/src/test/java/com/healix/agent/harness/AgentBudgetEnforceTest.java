package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.agent.enums.AgentTypeEnum;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A3 预算观测 vs A5 强制；CLIENT_GONE 独立于 enforce。
 */
class AgentBudgetEnforceTest {

    @AfterEach
    void cleanup() {
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
    }

    @Test
    void harnessEnforceDefaultsToFalse() {
        assertFalse(new AgentHarnessProperties().isEnforce());
    }

    @Test
    void factoriesDefaultToObserveModeAndAcceptConfig() {
        assertFalse(AgentExecutionBudget.forCareCopilot().enforce());
        assertFalse(AgentExecutionBudget.forPatient().enforce());
        assertTrue(AgentExecutionBudget.forCareCopilot(true).enforce());
        assertTrue(AgentExecutionBudget.forPatient(true).enforce());
        assertEquals(4, AgentExecutionBudget.forCareCopilot(false).maxToolCalls());
        assertEquals(4, AgentExecutionBudget.forPatient(true).maxToolCalls());
        assertEquals(100_000L, AgentExecutionBudget.forCareCopilot(true).deadlineMs());
        assertEquals(120_000L, AgentExecutionBudget.forPatient(false).deadlineMs());
    }

    @Test
    void observeModeDoesNotRejectOverMaxToolCalls() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AgentExecutionContext ctx = open(AgentExecutionBudget.forCareCopilot(false));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        // maxToolCalls=4 but already at 4 → enforce=false 只观测
        for (int i = 0; i < 4; i++) {
            ctx.incrementToolCalls();
        }
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, probe.runs.get());
        assertEquals(5, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void observeModeDoesNotRejectPastDeadline() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, false))
                .peopleId("p1")
                .sessionId("S")
                .startedAtMs(System.currentTimeMillis() - 50L));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertTrue(ctx.isPastDeadline());
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, probe.runs.get());
        ctx.closeCompleted();
    }

    @Test
    void enforceTrueStillRejectsToolCallsAndDeadline() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);

        AgentExecutionContext calls = open(new AgentExecutionBudget(4, 5, 0, 100_000L, 6, 4, 12, true));
        calls.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        AgentExecutionAbortedException toolCalls = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_CALLS, toolCalls.reason());
        assertEquals(0, probe.runs.get());
        calls.closeCompleted();

        AgentExecutionContext late = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, true))
                .peopleId("p1")
                .sessionId("S")
                .startedAtMs(System.currentTimeMillis() - 50L));
        late.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        AgentExecutionAbortedException deadline = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.DEADLINE, deadline.reason());
        assertEquals(0, probe.runs.get());
        late.closeCompleted();
    }

    @Test
    void clientGoneRejectsEvenWhenEnforceFalse() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AtomicBoolean gone = new AtomicBoolean(true);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(false))
                .peopleId("p1")
                .sessionId("S")
                .clientGoneSignal(gone::get)
                .clientCloseReason(() -> "CLIENT_GONE"));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.CLIENT_GONE, aborted.reason());
        assertEquals(0, probe.runs.get());
        ctx.closeCompleted();
    }

    @Test
    void sseTimeoutRejectsEvenWhenEnforceFalse() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invokerFor(probe);
        AtomicBoolean gone = new AtomicBoolean(true);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forPatient(false))
                .peopleId("p1")
                .sessionId("S")
                .clientGoneSignal(gone::get)
                .clientCloseReason(() -> "SSE_TIMEOUT"));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.SSE_TIMEOUT, aborted.reason());
        assertEquals(0, probe.runs.get());
        ctx.closeCompleted();
    }

    private static AgentExecutionContext open(AgentExecutionBudget budget) {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(budget)
                .peopleId("p1")
                .sessionId("S"));
    }

    static final class Probe {
        final AtomicInteger runs = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "probeOk",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeOk() {
            runs.incrementAndGet();
            return "ok";
        }
    }

    private static AgentToolInvoker invokerFor(Probe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(Probe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }
}
