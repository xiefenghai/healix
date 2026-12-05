package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Batch 1-D：Trace Scope + CompletenessLedger 内核集成验证。
 * 不 Mock 生产 API；不接 Sidecar / DB / Spring。
 */
class CompletenessIntegrationTest {

    private final TraceScopeManager scopes = new TraceScopeManager();
    private final CompletenessLedger ledger = new CompletenessLedger();

    // =========================================================================
    // A. 基础 Span 与 Ledger 一致性
    // =========================================================================

    @Test
    void A_spanCloseAndLedgerEvidenceAreNotSubstitutes_onlyTogetherCanComplete() {
        String traceId = "int-a";
        ledger.open(traceId);

        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            ledger.expectSpanClose(traceId, root.spanId());
            ledger.expect(traceId, LedgerEventKind.EVENT, "lifecycle");

            // 仅关闭 Span，无 Ledger 成功证据 → 不得 COMPLETE
            scopes.endSpan(root);
            assertEquals(SpanState.CLOSED, root.state());
            TraceCompletenessView onlySpan = ledger.reconcile(traceId);
            assertNotEquals(CompletenessStatus.COMPLETE, onlySpan.status());
            assertTrue(onlySpan.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED)
                    || onlySpan.hasReason(CompletenessReasonCode.MISSING_DETAIL));

            // 补齐 Evidence（含 Span 闭合证据）后可 COMPLETE
            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);
            ledger.evidence(traceId, LedgerEventKind.EVENT, "lifecycle", EvidenceOutcome.SUCCESS);
            TraceCompletenessView done = ledger.reconcile(traceId);
            assertEquals(CompletenessStatus.COMPLETE, done.status());
        }
    }

    @Test
    void A_ledgerSuccessWithoutSpanCloseStillBlocksWhenSpanExpected() {
        String traceId = "int-a2";
        ledger.open(traceId);

        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            ledger.expectSpanClose(traceId, root.spanId());
            ledger.expect(traceId, LedgerEventKind.EVENT, "ev");
            ledger.evidence(traceId, LedgerEventKind.EVENT, "ev", EvidenceOutcome.SUCCESS);
            // 故意不 endSpan、不 markSpanClosed
            TraceCompletenessView v = ledger.reconcile(traceId);
            assertEquals(CompletenessStatus.PARTIAL, v.status());
            assertTrue(v.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED));
            assertTrue(root.isOpen());
            scopes.endSpan(root);
            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);
            assertEquals(CompletenessStatus.COMPLETE, ledger.reconcile(traceId).status());
        }
    }

    // =========================================================================
    // B. 并行子任务隔离
    // =========================================================================

    @Test
    void B_parallelChildrenIsolateSpansAndLedgerReflectsFailure() throws Exception {
        String traceId = "int-b";
        ledger.open(traceId);

        try (TraceScopeManager.Scope parentScope = scopes.open(traceId)) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            ledger.expectSpanClose(traceId, parent.spanId());
            TraceSnapshot snap = scopes.captureContext();
            assertEquals(parent.spanId(), snap.parentSpanId());

            CyclicBarrier ready = new CyclicBarrier(2);
            CountDownLatch done = new CountDownLatch(2);
            AtomicReference<SpanHandle> handleA = new AtomicReference<>();
            AtomicReference<SpanHandle> handleB = new AtomicReference<>();
            AtomicReference<Throwable> err = new AtomicReference<>();

            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                Future<?> fa = pool.submit(() -> runOkChild(traceId, snap, ready, done, handleA, err));
                Future<?> fb = pool.submit(() -> runFailChild(traceId, snap, ready, done, handleB, err));
                assertTrue(done.await(5, TimeUnit.SECONDS));
                fa.get(1, TimeUnit.SECONDS);
                fb.get(1, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }

            assertNull(err.get());
            SpanHandle a = handleA.get();
            SpanHandle b = handleB.get();
            assertNotNull(a);
            assertNotNull(b);
            assertNotEquals(a.spanId(), b.spanId());
            assertEquals(parent.spanId(), a.parentSpanId());
            assertEquals(parent.spanId(), b.parentSpanId());
            assertEquals(SpanState.CLOSED, a.state());
            assertEquals(SpanState.FAILED, b.state());
            assertTrue(parent.isOpen()); // 父不得因子任务结束而关闭
            assertEquals(parent.spanId(), scopes.currentSpanId());

            // A 成功不得让整个 Trace COMPLETE（B 失败 + 父未闭合）
            TraceCompletenessView mid = ledger.reconcile(traceId);
            assertNotEquals(CompletenessStatus.COMPLETE, mid.status());
            assertTrue(
                    mid.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED)
                            || mid.hasReason(CompletenessReasonCode.CORE_FAILED)
                            || mid.hasReason(CompletenessReasonCode.MISSING_DETAIL));

            scopes.endSpan(parent);
            ledger.markSpanClosed(traceId, parent.spanId(), EvidenceOutcome.SUCCESS);
            // B 已登记 FAILED evidence → 仍不得 COMPLETE
            TraceCompletenessView after = ledger.reconcile(traceId);
            assertNotEquals(CompletenessStatus.COMPLETE, after.status());
            assertEquals(CompletenessStatus.PARTIAL, after.status());
            assertTrue(after.hasReason(CompletenessReasonCode.CORE_FAILED)
                    || after.sealed());
        }
    }

    private void runOkChild(
            String traceId,
            TraceSnapshot snap,
            CyclicBarrier ready,
            CountDownLatch done,
            AtomicReference<SpanHandle> out,
            AtomicReference<Throwable> err) {
        try (TraceScopeManager.Scope child = scopes.restoreContext(snap)) {
            ready.await(5, TimeUnit.SECONDS);
            SpanHandle tool = scopes.startSpan("TOOL", "tool-a");
            out.set(tool);
            ledger.expectSpanClose(traceId, tool.spanId());
            ledger.expect(traceId, LedgerEventKind.EVENT, "tool-a-done");
            scopes.endSpan(tool);
            ledger.markSpanClosed(traceId, tool.spanId(), EvidenceOutcome.SUCCESS);
            ledger.evidence(traceId, LedgerEventKind.EVENT, "tool-a-done", EvidenceOutcome.SUCCESS);
        } catch (Throwable t) {
            err.compareAndSet(null, t);
        } finally {
            done.countDown();
        }
    }

    private void runFailChild(
            String traceId,
            TraceSnapshot snap,
            CyclicBarrier ready,
            CountDownLatch done,
            AtomicReference<SpanHandle> out,
            AtomicReference<Throwable> err) {
        try (TraceScopeManager.Scope child = scopes.restoreContext(snap)) {
            ready.await(5, TimeUnit.SECONDS);
            SpanHandle tool = scopes.startSpan("TOOL", "tool-b");
            out.set(tool);
            ledger.expectSpanClose(traceId, tool.spanId());
            ledger.expect(traceId, LedgerEventKind.EVENT, "tool-b-done");
            scopes.failSpan(tool, "TOOL_BOOM");
            ledger.markSpanClosed(traceId, tool.spanId(), EvidenceOutcome.FAILED);
            ledger.evidence(traceId, LedgerEventKind.EVENT, "tool-b-done", EvidenceOutcome.FAILED);
        } catch (Throwable t) {
            err.compareAndSet(null, t);
        } finally {
            done.countDown();
        }
    }

    // =========================================================================
    // C. 跨线程 Snapshot
    // =========================================================================

    @Test
    void C_crossThreadSnapshotRestoreNoSpanOrTraceBleed() throws Exception {
        String traceId = "int-c";
        ledger.open(traceId);

        try (TraceScopeManager.Scope parentScope = scopes.open(traceId)) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            ledger.expectSpanClose(traceId, parent.spanId());
            TraceSnapshot snap = scopes.captureContext();

            int n = 4;
            CyclicBarrier barrier = new CyclicBarrier(n);
            CountDownLatch done = new CountDownLatch(n);
            List<AtomicReference<String>> spanIds = new ArrayList<>();
            List<AtomicReference<String>> parents = new ArrayList<>();
            List<AtomicReference<String>> currents = new ArrayList<>();
            List<AtomicReference<String>> traces = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                spanIds.add(new AtomicReference<>());
                parents.add(new AtomicReference<>());
                currents.add(new AtomicReference<>());
                traces.add(new AtomicReference<>());
            }
            AtomicReference<Throwable> err = new AtomicReference<>();

            ExecutorService pool = Executors.newFixedThreadPool(n);
            try {
                for (int i = 0; i < n; i++) {
                    final int idx = i;
                    pool.submit(() -> {
                        try (TraceScopeManager.Scope restored = scopes.restoreContext(snap)) {
                            barrier.await(5, TimeUnit.SECONDS);
                            SpanHandle child = scopes.startSpan("TOOL", "c-" + idx);
                            spanIds.get(idx).set(child.spanId());
                            parents.get(idx).set(child.parentSpanId());
                            currents.get(idx).set(scopes.currentSpanId());
                            traces.get(idx).set(scopes.currentTraceId());
                            ledger.expectSpanClose(traceId, child.spanId());
                            scopes.endSpan(child);
                            ledger.markSpanClosed(traceId, child.spanId(), EvidenceOutcome.SUCCESS);
                            // 退出 restore Scope 后本线程应无串到兄弟
                        } catch (Throwable t) {
                            err.compareAndSet(null, t);
                        } finally {
                            done.countDown();
                        }
                    });
                }
                assertTrue(done.await(5, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }

            assertNull(err.get());
            for (int i = 0; i < n; i++) {
                assertEquals(parent.spanId(), parents.get(i).get());
                assertEquals(traceId, traces.get(i).get());
                assertEquals(spanIds.get(i).get(), currents.get(i).get());
            }
            // 兄弟互不为 parent
            for (int i = 0; i < n; i++) {
                for (int j = 0; j < n; j++) {
                    if (i != j) {
                        assertNotEquals(spanIds.get(j).get(), parents.get(i).get());
                    }
                }
            }
            assertTrue(parent.isOpen());
            assertEquals(parent.spanId(), scopes.currentSpanId());
            assertEquals(traceId, scopes.currentTraceId());

            scopes.endSpan(parent);
            ledger.markSpanClosed(traceId, parent.spanId(), EvidenceOutcome.SUCCESS);
            // 仅 Span 证据齐；无其他 expect → COMPLETE（本场景只有 SPAN expects）
            assertEquals(CompletenessStatus.COMPLETE, ledger.reconcile(traceId).status());
        }
        assertNull(scopes.currentSpanId());
    }

    // =========================================================================
    // D. 异常、取消、未闭合、重复关闭
    // =========================================================================

    @Test
    void D_exceptionCancelTimeoutAndUnclosedSpanBlockComplete() throws Exception {
        String traceId = "int-d";
        ledger.open(traceId);

        try (TraceScopeManager.Scope parentScope = scopes.open(traceId)) {
            SpanHandle parent = scopes.startSpan("AGENT", "parent");
            ledger.expectSpanClose(traceId, parent.spanId());
            TraceSnapshot snap = scopes.captureContext();

            CountDownLatch started = new CountDownLatch(3);
            CountDownLatch releaseCancel = new CountDownLatch(1);
            CountDownLatch workersDone = new CountDownLatch(3);
            AtomicReference<SpanHandle> unclosed = new AtomicReference<>();
            AtomicReference<SpanHandle> failed = new AtomicReference<>();
            AtomicReference<SpanHandle> cancelled = new AtomicReference<>();
            AtomicReference<String> parentAfter = new AtomicReference<>();

            ExecutorService pool = Executors.newFixedThreadPool(3);
            try {
                // 异常子任务
                pool.submit(() -> {
                    try (TraceScopeManager.Scope s = scopes.restoreContext(snap)) {
                        SpanHandle h = scopes.startSpan("TOOL", "boom");
                        failed.set(h);
                        ledger.expectSpanClose(traceId, h.spanId());
                        started.countDown();
                        scopes.failSpan(h, "CHILD_EX");
                        ledger.markSpanClosed(traceId, h.spanId(), EvidenceOutcome.FAILED);
                    } finally {
                        workersDone.countDown();
                    }
                });
                // 取消模拟：failSpan(CANCELLED)，与异常路径区分
                pool.submit(() -> {
                    try (TraceScopeManager.Scope s = scopes.restoreContext(snap)) {
                        SpanHandle h = scopes.startSpan("TOOL", "cancel");
                        cancelled.set(h);
                        ledger.expectSpanClose(traceId, h.spanId());
                        started.countDown();
                        assertTrue(releaseCancel.await(5, TimeUnit.SECONDS));
                        scopes.failSpan(h, "CANCELLED");
                        ledger.markSpanClosed(traceId, h.spanId(), EvidenceOutcome.FAILED);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    } finally {
                        workersDone.countDown();
                    }
                });
                // 超时/未闭合模拟：创建后不关闭，靠 Scope.close 强制 SCOPE_CLOSED
                pool.submit(() -> {
                    TraceScopeManager.Scope s = scopes.restoreContext(snap);
                    try {
                        SpanHandle h = scopes.startSpan("TOOL", "timeout-open");
                        unclosed.set(h);
                        ledger.expectSpanClose(traceId, h.spanId());
                        started.countDown();
                        // 不 endSpan：模拟超时未收尾
                    } finally {
                        s.close(); // 强制 SCOPE_CLOSED
                        workersDone.countDown();
                    }
                });

                assertTrue(started.await(5, TimeUnit.SECONDS));
                releaseCancel.countDown();
                assertTrue(workersDone.await(5, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }

            parentAfter.set(scopes.currentSpanId());
            assertEquals(parent.spanId(), parentAfter.get());
            assertTrue(parent.isOpen());

            assertEquals(SpanState.FAILED, failed.get().state());
            assertEquals(SpanState.FAILED, cancelled.get().state());
            assertEquals(SpanState.FAILED, unclosed.get().state());
            assertEquals("SCOPE_CLOSED", unclosed.get().errorCode());

            // 未向 Ledger 补 SUCCESS 闭合证据 → SPAN_NOT_CLOSED（强制 fail 的 handle 仍缺 SUCCESS evidence）
            TraceCompletenessView v = ledger.reconcile(traceId);
            assertNotEquals(CompletenessStatus.COMPLETE, v.status());
            assertTrue(v.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED)
                    || v.hasReason(CompletenessReasonCode.CORE_FAILED)
                    || v.status() == CompletenessStatus.PARTIAL);

            // 重复关闭幂等 / 冲突
            assertEquals(SpanHandle.CloseOutcome.ALREADY_CLOSED, failed.get().closeFailed("X"));
            assertEquals(SpanHandle.CloseOutcome.CONFLICT, failed.get().closeNormal());

            scopes.endSpan(parent);
        }
    }

    @Test
    void D_parentContextRestoredAfterChildException() throws Exception {
        String traceId = "int-d2";
        ledger.open(traceId);
        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
            SpanHandle parent = scopes.startSpan("AGENT", "p");
            TraceSnapshot snap = scopes.captureContext();
            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                Future<?> f = pool.submit(() -> {
                    try (TraceScopeManager.Scope child = scopes.restoreContext(snap)) {
                        SpanHandle h = scopes.startSpan("TOOL", "x");
                        scopes.failSpan(h, "ERR");
                        throw new RuntimeException("boom");
                    }
                });
                assertThrows(Exception.class, () -> f.get(3, TimeUnit.SECONDS));
            } finally {
                pool.shutdownNow();
            }
            assertEquals(parent.spanId(), scopes.currentSpanId());
            assertTrue(parent.isOpen());
            scopes.endSpan(parent);
        }
        assertNull(scopes.currentTraceId());
    }

    // =========================================================================
    // E. Ledger 三态与终态纪律（与 Scope 组合）
    // =========================================================================

    @Test
    void E_headerPendingThenDetailSuccessWithClosedSpans() {
        String traceId = "int-e1";
        ledger.open(traceId);
        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            ledger.expectSpanClose(traceId, root.spanId());
            scopes.endSpan(root);
            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);

            ledger.markHeaderCommitted(traceId);
            TraceCompletenessView pending = ledger.reconcile(traceId);
            assertEquals(CompletenessStatus.PARTIAL, pending.status());
            assertTrue(pending.hasReason(CompletenessReasonCode.DETAILS_PENDING));

            ledger.markDetailResult(traceId, "d1", EvidenceOutcome.SUCCESS);
            assertEquals(CompletenessStatus.COMPLETE, ledger.reconcile(traceId).status());
        }
    }

    @Test
    void E_spansDoneButDetailsPendingBlocksComplete() {
        String traceId = "int-e2";
        ledger.open(traceId);
        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
            SpanHandle root = scopes.startSpan("AGENT", "root");
            SpanHandle child = scopes.startSpan("TOOL", "t");
            ledger.expectSpanClose(traceId, root.spanId());
            ledger.expectSpanClose(traceId, child.spanId());
            scopes.endSpan(child);
            scopes.endSpan(root);
            ledger.markSpanClosed(traceId, child.spanId(), EvidenceOutcome.SUCCESS);
            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);
            ledger.markHeaderCommitted(traceId);
            TraceCompletenessView v = ledger.reconcile(traceId);
            assertEquals(CompletenessStatus.PARTIAL, v.status());
            assertTrue(v.hasReason(CompletenessReasonCode.DETAILS_PENDING));
        }
    }

    @Test
    void E_writeFailedUncertainContextQueueLedgerLostAndSeal() {
        // WRITE_FAILED
        ledger.open("e-fail");
        try (TraceScopeManager.Scope s = scopes.open("e-fail")) {
            SpanHandle h = scopes.startSpan("AGENT", "r");
            ledger.expectSpanClose("e-fail", h.spanId());
            scopes.endSpan(h);
            ledger.markSpanClosed("e-fail", h.spanId(), EvidenceOutcome.SUCCESS);
            ledger.markHeaderCommitted("e-fail");
            ledger.markDetailResult("e-fail", "d", EvidenceOutcome.FAILED);
            TraceCompletenessView v = ledger.reconcile("e-fail");
            assertEquals(CompletenessStatus.PARTIAL, v.status());
            assertTrue(v.hasReason(CompletenessReasonCode.WRITE_FAILED));
            assertTrue(v.sealed());
        }

        // WRITE_UNCERTAIN
        ledger.open("e-unc");
        ledger.markHeaderCommitted("e-unc");
        ledger.markDetailResult("e-unc", "d", EvidenceOutcome.UNCERTAIN);
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("e-unc").status());
        assertTrue(ledger.reconcile("e-unc").hasReason(CompletenessReasonCode.WRITE_UNCERTAIN));

        // CONTEXT_LOST
        ledger.open("e-ctx");
        ledger.expect("e-ctx", LedgerEventKind.EVENT, "x");
        ledger.evidence("e-ctx", LedgerEventKind.EVENT, "x", EvidenceOutcome.SUCCESS);
        ledger.markContextLost("e-ctx");
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("e-ctx").status());

        // QUEUE_DROPPED
        ledger.open("e-drop");
        try (TraceScopeManager.Scope s = scopes.open("e-drop")) {
            SpanHandle h = scopes.startSpan("AGENT", "r");
            ledger.expectSpanClose("e-drop", h.spanId());
            scopes.endSpan(h);
            ledger.markSpanClosed("e-drop", h.spanId(), EvidenceOutcome.SUCCESS);
            ledger.markQueueDropped("e-drop", "q1");
            TraceCompletenessView v = ledger.reconcile("e-drop");
            assertEquals(CompletenessStatus.PARTIAL, v.status());
            assertTrue(v.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
        }

        // LEDGER_LOST
        ledger.open("e-lost");
        ledger.expect("e-lost", LedgerEventKind.EVENT, "a");
        ledger.evidence("e-lost", LedgerEventKind.EVENT, "a", EvidenceOutcome.SUCCESS);
        ledger.markLedgerLost("e-lost");
        TraceCompletenessView lost = ledger.reconcile("e-lost");
        assertEquals(CompletenessStatus.UNKNOWN, lost.status());
        assertTrue(lost.hasReason(CompletenessReasonCode.LEDGER_LOST));

        // 多原因
        ledger.open("e-multi");
        ledger.markHeaderCommitted("e-multi");
        ledger.expectSpanClose("e-multi", "open-span");
        ledger.markQueueDropped("e-multi", "d");
        ledger.addReason("e-multi", CompletenessReasonCode.SHUTDOWN_DISCARD);
        TraceCompletenessView multi = ledger.reconcile("e-multi");
        assertEquals(CompletenessStatus.PARTIAL, multi.status());
        assertTrue(multi.hasReason(CompletenessReasonCode.DETAILS_PENDING));
        assertTrue(multi.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED));
        assertTrue(multi.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
        assertTrue(multi.hasReason(CompletenessReasonCode.SHUTDOWN_DISCARD));

        // seal 后迟到证据
        ledger.open("e-seal");
        ledger.expect("e-seal", LedgerEventKind.EVENT, "a");
        ledger.expect("e-seal", LedgerEventKind.EVENT, "b");
        ledger.evidence("e-seal", LedgerEventKind.EVENT, "a", EvidenceOutcome.SUCCESS);
        assertEquals(CompletenessStatus.PARTIAL, ledger.reconcile("e-seal").status());
        ledger.seal("e-seal");
        ledger.evidence("e-seal", LedgerEventKind.EVENT, "b", EvidenceOutcome.SUCCESS);
        assertEquals(CompletenessStatus.PARTIAL, ledger.reconcile("e-seal").status());

        // UNKNOWN 不升级 COMPLETE
        ledger.open("e-unk");
        ledger.addReason("e-unk", CompletenessReasonCode.LEGACY);
        ledger.expect("e-unk", LedgerEventKind.EVENT, "z");
        ledger.evidence("e-unk", LedgerEventKind.EVENT, "z", EvidenceOutcome.SUCCESS);
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("e-unk").status());
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("e-unk").status());
    }

    // =========================================================================
    // F. 并发与幂等
    // =========================================================================

    @Test
    void F_concurrentExpectEvidenceSpanCloseAndReconcileAcrossTraces() throws Exception {
        int traces = 3;
        int eventsPerTrace = 20;
        ExecutorService pool = Executors.newFixedThreadPool(12);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(traces * 2);
        AtomicInteger conflicts = new AtomicInteger();
        AtomicReference<Throwable> err = new AtomicReference<>();

        try {
            for (int t = 0; t < traces; t++) {
                final String traceId = "int-f-" + t;
                ledger.open(traceId);
                pool.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        try (TraceScopeManager.Scope scope = scopes.open(traceId)) {
                            SpanHandle root = scopes.startSpan("AGENT", "root");
                            ledger.expectSpanClose(traceId, root.spanId());
                            for (int i = 0; i < eventsPerTrace; i++) {
                                String id = "e-" + i;
                                ledger.expect(traceId, LedgerEventKind.EVENT, id);
                                ledger.expect(traceId, LedgerEventKind.EVENT, id); // 重复
                                ledger.evidence(
                                        traceId, LedgerEventKind.EVENT, id, EvidenceOutcome.SUCCESS);
                                ledger.evidence(
                                        traceId, LedgerEventKind.EVENT, id, EvidenceOutcome.SUCCESS);
                            }
                            // 并发关闭同一 Span
                            SpanHandle.CloseOutcome o1 = root.closeNormal();
                            SpanHandle.CloseOutcome o2 = root.closeNormal();
                            if (o1 == SpanHandle.CloseOutcome.CLOSED_NOW) {
                                scopes.endSpan(root); // ALREADY path inside manager
                            } else if (o2 == SpanHandle.CloseOutcome.CLOSED_NOW) {
                                // 另一路径已关
                            }
                            if (!root.isOpen()) {
                                // 若 closeNormal 已关，endSpan 走幂等
                                try {
                                    scopes.endSpan(root);
                                } catch (IllegalStateException conflict) {
                                    conflicts.incrementAndGet();
                                }
                            }
                            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);
                            ledger.markSpanClosed(traceId, root.spanId(), EvidenceOutcome.SUCCESS);
                        }
                    } catch (Throwable t1) {
                        err.compareAndSet(null, t1);
                    } finally {
                        done.countDown();
                    }
                });
                pool.submit(() -> {
                    try {
                        start.await(5, TimeUnit.SECONDS);
                        for (int r = 0; r < 10; r++) {
                            ledger.reconcile(traceId);
                        }
                    } catch (Throwable t1) {
                        // 可能 ledger 尚未 open span；忽略 IllegalState 以外
                        if (!(t1 instanceof IllegalStateException)) {
                            err.compareAndSet(null, t1);
                        }
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertTrue(done.await(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertNull(err.get());
        for (int t = 0; t < traces; t++) {
            String traceId = "int-f-" + t;
            TraceCompletenessView v = ledger.reconcile(traceId);
            assertEquals(CompletenessStatus.COMPLETE, v.status(), "trace " + traceId);
            assertEquals(eventsPerTrace + 1, v.expectCount()); // events + span
            // 不同 Trace 隔离：互不影响已由各自 COMPLETE 证明
        }
    }

    @Test
    void F_sameEvidenceConflictDoesNotOverwriteUnderConcurrency() throws Exception {
        String traceId = "int-f2";
        ledger.open(traceId);
        ledger.expect(traceId, LedgerEventKind.EVENT, "same");
        CyclicBarrier barrier = new CyclicBarrier(2);
        CountDownLatch done = new CountDownLatch(2);
        AtomicInteger accepted = new AtomicInteger();
        AtomicInteger duplicate = new AtomicInteger();
        AtomicInteger conflict = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    LedgerRegisterOutcome o =
                            ledger.evidence(
                                    traceId, LedgerEventKind.EVENT, "same", EvidenceOutcome.SUCCESS);
                    tally(o, accepted, duplicate, conflict);
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
            pool.submit(() -> {
                try {
                    barrier.await(5, TimeUnit.SECONDS);
                    LedgerRegisterOutcome o =
                            ledger.evidence(
                                    traceId, LedgerEventKind.EVENT, "same", EvidenceOutcome.FAILED);
                    tally(o, accepted, duplicate, conflict);
                } catch (Exception ignored) {
                } finally {
                    done.countDown();
                }
            });
            assertTrue(done.await(5, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, accepted.get());
        assertEquals(1, conflict.get() + duplicate.get());
        // 先到的结果保留：若 SUCCESS 先到 → COMPLETE；若 FAILED 先到 → PARTIAL
        TraceCompletenessView v = ledger.reconcile(traceId);
        assertTrue(
                v.status() == CompletenessStatus.COMPLETE
                        || (v.status() == CompletenessStatus.PARTIAL
                                && v.hasReason(CompletenessReasonCode.CORE_FAILED)));
        // 冲突不得变成「两个都生效」的混乱态：证据计数为 1
        assertEquals(1, v.evidenceCount());
    }

    private static void tally(
            LedgerRegisterOutcome o,
            AtomicInteger accepted,
            AtomicInteger duplicate,
            AtomicInteger conflict) {
        switch (o) {
            case ACCEPTED -> accepted.incrementAndGet();
            case DUPLICATE -> duplicate.incrementAndGet();
            case CONFLICT -> conflict.incrementAndGet();
        }
    }
}
