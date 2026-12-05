package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TraceScopeManagerTest {

    private final TraceScopeManager scopes = new TraceScopeManager();

    @Test
    void rootAndChildParentRelationship() {
        try (TraceScopeManager.Scope scope = scopes.open("trace-a")) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            assertNull(root.parentSpanId());
            assertEquals(root.spanId(), scopes.currentSpanId());

            SpanHandle child = scopes.startSpan("MODEL", "m1");
            assertEquals(root.spanId(), child.parentSpanId());
            assertEquals(child.spanId(), scopes.currentSpanId());

            scopes.endSpan(child);
            assertEquals(root.spanId(), scopes.currentSpanId());
            scopes.endSpan(root);
            assertNull(scopes.currentSpanId());
        }
        assertNull(scopes.currentTraceId());
    }

    @Test
    void failSpanThenEndSpanIsConflict() {
        try (TraceScopeManager.Scope scope = scopes.open("trace-b")) {
            SpanHandle s = scopes.startSpan("TOOL", "t1");
            scopes.failSpan(s, "BOOM");
            assertEquals(SpanState.FAILED, s.state());
            assertThrows(IllegalStateException.class, () -> scopes.endSpan(s));
            assertEquals(SpanState.FAILED, s.state());
            assertEquals("BOOM", s.errorCode());
        }
    }

    @Test
    void endSpanIdempotentWhenAlreadyClosed() {
        try (TraceScopeManager.Scope scope = scopes.open("trace-b2")) {
            SpanHandle s = scopes.startSpan("TOOL", "t2");
            scopes.endSpan(s);
            assertEquals(SpanState.CLOSED, s.state());
            scopes.endSpan(s);
            assertEquals(SpanState.CLOSED, s.state());
        }
    }

    @Test
    void scopeCloseForcesOpenSpansAndClearsThread() {
        TraceScopeManager.Scope scope = scopes.open("trace-c");
        SpanHandle open = scopes.startSpan("AGENT", "root");
        assertTrue(open.isOpen());
        scope.close();
        assertEquals(SpanState.FAILED, open.state());
        assertEquals("SCOPE_CLOSED", open.errorCode());
        assertNull(scopes.currentSpanId());
        assertNull(scopes.currentTraceId());
    }

    @Test
    void differentTracesDoNotShareThreadBindingAfterClose() {
        try (TraceScopeManager.Scope s1 = scopes.open("t1")) {
            scopes.startSpan("AGENT", "a");
            assertEquals("t1", scopes.currentTraceId());
        }
        try (TraceScopeManager.Scope s2 = scopes.open("t2")) {
            assertEquals("t2", scopes.currentTraceId());
            SpanHandle r = scopes.startSpan("AGENT", "b");
            assertEquals("t2", r.traceId());
            scopes.endSpan(r);
        }
        assertNull(scopes.currentTraceId());
    }

    @Test
    void captureRestoreRoundTripOnSameThread() {
        try (TraceScopeManager.Scope s = scopes.open("t-snap")) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            TraceSnapshot snap = scopes.captureContext();
            assertEquals(root.spanId(), snap.parentSpanId());

            try (TraceScopeManager.Scope restored = scopes.restoreContext(snap)) {
                SpanHandle tool = scopes.startSpan("TOOL", "tool");
                assertEquals(root.spanId(), tool.parentSpanId());
                scopes.endSpan(tool);
            }
            assertEquals(root.spanId(), scopes.currentSpanId());
            scopes.endSpan(root);
        }
    }

    @Test
    void snapshotMissingThrowsOnCaptureWithoutScope() {
        assertThrows(IllegalStateException.class, scopes::captureContext);
        assertThrows(IllegalStateException.class, () -> scopes.startSpan("AGENT", "x"));
    }

    @Test
    void threadReuseDoesNotLeakPreviousTrace() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            pool.submit(() -> {
                        try (TraceScopeManager.Scope s = scopes.open("reuse-1")) {
                            scopes.startSpan("AGENT", "a");
                        }
                        return null;
                    })
                    .get(2, TimeUnit.SECONDS);

            String leaked = pool.submit(scopes::currentTraceId).get(2, TimeUnit.SECONDS);
            assertNull(leaked);

            String id = pool.submit(() -> {
                        try (TraceScopeManager.Scope s = scopes.open("reuse-2")) {
                            return scopes.currentTraceId();
                        }
                    })
                    .get(2, TimeUnit.SECONDS);
            assertEquals("reuse-2", id);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void parallelChildrenShareParentAndIsolateCurrent() throws Exception {
        try (TraceScopeManager.Scope parentScope = scopes.open("parallel")) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            TraceSnapshot snap = scopes.captureContext();
            assertEquals(parent.spanId(), snap.parentSpanId());

            CyclicBarrier ready = new CyclicBarrier(2);
            CountDownLatch done = new CountDownLatch(2);
            AtomicReference<String> id1 = new AtomicReference<>();
            AtomicReference<String> id2 = new AtomicReference<>();
            AtomicReference<String> p1 = new AtomicReference<>();
            AtomicReference<String> p2 = new AtomicReference<>();
            AtomicReference<String> cur1 = new AtomicReference<>();
            AtomicReference<String> cur2 = new AtomicReference<>();
            AtomicReference<Throwable> err = new AtomicReference<>();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<?> f1 = pool.submit(() -> runChild(snap, ready, done, id1, p1, cur1, err, false));
                Future<?> f2 = pool.submit(() -> runChild(snap, ready, done, id2, p2, cur2, err, true));
                assertTrue(done.await(5, TimeUnit.SECONDS));
                f1.get(1, TimeUnit.SECONDS);
                f2.get(1, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            assertNull(err.get());
            assertNotNull(id1.get());
            assertNotNull(id2.get());
            assertNotEquals(id1.get(), id2.get());
            assertEquals(parent.spanId(), p1.get());
            assertEquals(parent.spanId(), p2.get());
            assertEquals(id1.get(), cur1.get());
            assertEquals(id2.get(), cur2.get());

            // 父仍 OPEN：子任务结束不得关闭父
            assertTrue(parent.isOpen());
            assertEquals(parent.spanId(), scopes.currentSpanId());
            scopes.endSpan(parent);
        }
    }

    private void runChild(
            TraceSnapshot snap,
            CyclicBarrier ready,
            CountDownLatch done,
            AtomicReference<String> spanIdOut,
            AtomicReference<String> parentOut,
            AtomicReference<String> currentOut,
            AtomicReference<Throwable> err,
            boolean fail) {
        try (TraceScopeManager.Scope childScope = scopes.restoreContext(snap)) {
            ready.await(5, TimeUnit.SECONDS);
            SpanHandle tool = scopes.startSpan("TOOL", fail ? "tool-fail" : "tool-ok");
            spanIdOut.set(tool.spanId());
            parentOut.set(tool.parentSpanId());
            currentOut.set(scopes.currentSpanId());
            Thread.sleep(30);
            if (fail) {
                scopes.failSpan(tool, "CHILD_FAIL");
            } else {
                scopes.endSpan(tool);
            }
        } catch (Throwable t) {
            err.compareAndSet(null, t);
        } finally {
            done.countDown();
        }
    }
}
