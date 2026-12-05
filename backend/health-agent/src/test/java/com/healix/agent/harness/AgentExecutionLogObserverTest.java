package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AgentExecutionLogObserverTest {

    @AfterEach
    void clear() {
        AgentExecutionLog.setObserver(null);
    }

    @Test
    void observerReceivesEventsWithoutChangingFormat() {
        List<String> events = new ArrayList<>();
        AgentExecutionLog.setObserver((level, event, fields) -> events.add(level + ":" + event));
        AgentExecutionLog.info("REQUEST_RECEIVED", Map.of("traceId", "t1"));
        AgentExecutionLog.warn("BUDGET_WARN", Map.of("item", "x"));
        AgentExecutionLog.error("EXECUTION_FAILED", Map.of("status", "FAILED"));
        assertEquals(List.of("INFO:REQUEST_RECEIVED", "WARN:BUDGET_WARN", "ERROR:EXECUTION_FAILED"), events);
    }

    @Test
    void observerExceptionDoesNotPropagate() {
        AtomicInteger calls = new AtomicInteger();
        AgentExecutionLog.setObserver((level, event, fields) -> {
            calls.incrementAndGet();
            throw new RuntimeException("boom");
        });
        AgentExecutionLog.info("REQUEST_RECEIVED", Map.of("traceId", "t1"));
        assertEquals(1, calls.get());
        assertTrue(true, "info returned normally");
    }
}
