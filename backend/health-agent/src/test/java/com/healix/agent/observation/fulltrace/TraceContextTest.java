package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TraceContextTest {

    @Test
    void requiresTraceId() {
        assertThrows(IllegalArgumentException.class, () -> TraceContext.of(null));
        assertThrows(IllegalArgumentException.class, () -> TraceContext.of("  "));
    }

    @Test
    void fieldsAndEquality() {
        TraceContext a = TraceContext.of("t1", "e1", "PATIENT");
        TraceContext b = TraceContext.of("t1", "e1", "PATIENT");
        TraceContext c = TraceContext.of("t2");
        assertEquals("t1", a.traceId());
        assertEquals("e1", a.executionId());
        assertEquals("PATIENT", a.agentType());
        assertEquals(a, b);
        assertNotEquals(a, c);
        assertNull(c.executionId());
    }

    @Test
    void differentTracesAreDistinct() {
        assertNotEquals(TraceContext.of("aaa"), TraceContext.of("bbb"));
    }
}
