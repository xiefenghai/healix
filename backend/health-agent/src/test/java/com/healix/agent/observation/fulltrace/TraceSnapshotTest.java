package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceSnapshotTest {

    private final TraceScopeManager scopes = new TraceScopeManager();

    @Test
    void factoryRequiresTraceId() {
        assertThrows(IllegalArgumentException.class, () -> TraceSnapshot.of(null, "p", "c"));
        assertThrows(IllegalArgumentException.class, () -> TraceSnapshot.of("  ", "p", "c"));
    }

    @Test
    void immutableFields() {
        TraceSnapshot snap = TraceSnapshot.of("t1", "parent-1", "parent-1");
        assertEquals("t1", snap.traceId());
        assertEquals("parent-1", snap.parentSpanId());
        assertEquals("parent-1", snap.currentSpanId());
        assertTrue(snap.hasParentSpan());
        TraceSnapshot rootish = TraceSnapshot.of("t1", null, null);
        assertNull(rootish.parentSpanId());
        assertFalse(rootish.hasParentSpan());
    }

    @Test
    void captureAndRestoreOnWorkerThread() throws Exception {
        try (TraceScopeManager.Scope parentScope = scopes.open("snap-cross")) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            TraceSnapshot snap = scopes.captureContext();
            assertEquals(parent.spanId(), snap.parentSpanId());

            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<String> childParent = pool.submit(() -> {
                    try (TraceScopeManager.Scope restored = scopes.restoreContext(snap)) {
                        SpanHandle child = scopes.startSpan("TOOL", "worker");
                        String pp = child.parentSpanId();
                        scopes.endSpan(child);
                        return pp;
                    }
                });
                assertEquals(parent.spanId(), childParent.get(3, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }

            assertTrue(parent.isOpen());
            assertEquals(parent.spanId(), scopes.currentSpanId());
            scopes.endSpan(parent);
        }
    }

    @Test
    void childExceptionDoesNotCorruptSiblingOrParent() throws Exception {
        try (TraceScopeManager.Scope parentScope = scopes.open("snap-fail")) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            TraceSnapshot snap = scopes.captureContext();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            AtomicReference<String> okId = new AtomicReference<>();
            AtomicReference<String> failId = new AtomicReference<>();
            try {
                Future<?> ok = pool.submit(() -> {
                    try (TraceScopeManager.Scope r = scopes.restoreContext(snap)) {
                        SpanHandle h = scopes.startSpan("TOOL", "ok");
                        okId.set(h.spanId());
                        scopes.endSpan(h);
                    }
                    return null;
                });
                Future<?> bad = pool.submit(() -> {
                    try (TraceScopeManager.Scope r = scopes.restoreContext(snap)) {
                        SpanHandle h = scopes.startSpan("TOOL", "bad");
                        failId.set(h.spanId());
                        scopes.failSpan(h, "CHILD_ERR");
                        throw new RuntimeException("child boom");
                    }
                });
                ok.get(3, TimeUnit.SECONDS);
                assertThrows(Exception.class, () -> bad.get(3, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }

            assertNotNull(okId.get());
            assertNotNull(failId.get());
            assertNotEquals(okId.get(), failId.get());
            assertTrue(parent.isOpen());
            assertEquals(parent.spanId(), scopes.currentSpanId());
            scopes.endSpan(parent);
        }
    }

    @Test
    void restoreNullSnapshotRejected() {
        assertThrows(NullPointerException.class, () -> scopes.restoreContext(null));
    }

    @Test
    void missingScopeDoesNotInventParent() {
        assertThrows(IllegalStateException.class, scopes::captureContext);
        assertNull(scopes.currentSpanId());
        assertNull(scopes.currentTraceId());
    }
}
