package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SpanHandleTest {

    @Test
    void normalClose() {
        SpanHandle h = SpanHandle.open("t1", null, "AGENT", "root", 1L);
        assertTrue(h.isOpen());
        assertEquals(SpanHandle.CloseOutcome.CLOSED_NOW, h.closeNormal());
        assertEquals(SpanState.CLOSED, h.state());
        assertNotNull(h.endedAtMs());
        assertEquals(SpanHandle.CloseOutcome.ALREADY_CLOSED, h.closeNormal());
    }

    @Test
    void failedClose() {
        SpanHandle h = SpanHandle.open("t1", "p1", "TOOL", "tool-a", 1L);
        assertEquals("p1", h.parentSpanId());
        assertEquals(SpanHandle.CloseOutcome.CLOSED_NOW, h.closeFailed("ERR"));
        assertEquals(SpanState.FAILED, h.state());
        assertEquals("ERR", h.errorCode());
        assertEquals(SpanHandle.CloseOutcome.ALREADY_CLOSED, h.closeFailed("ERR2"));
        assertEquals("ERR", h.errorCode());
    }

    @Test
    void conflictWhenClosingToDifferentTerminalState() {
        SpanHandle h = SpanHandle.open("t1", null, "AGENT", "root", 1L);
        assertEquals(SpanHandle.CloseOutcome.CLOSED_NOW, h.closeNormal());
        assertEquals(SpanHandle.CloseOutcome.CONFLICT, h.closeFailed("X"));
        assertEquals(SpanState.CLOSED, h.state());
        assertNull(h.errorCode());
    }

    @Test
    void concurrentCloseOnlyOnce() throws Exception {
        SpanHandle h = SpanHandle.open("t1", null, "AGENT", "root", 1L);
        AtomicInteger closedNow = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Callable<SpanHandle.CloseOutcome>> tasks = new ArrayList<>();
            for (int i = 0; i < 32; i++) {
                tasks.add(h::closeNormal);
            }
            for (Future<SpanHandle.CloseOutcome> f : pool.invokeAll(tasks)) {
                if (f.get() == SpanHandle.CloseOutcome.CLOSED_NOW) {
                    closedNow.incrementAndGet();
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, closedNow.get());
        assertFalse(h.isOpen());
    }
}
