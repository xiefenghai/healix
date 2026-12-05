package com.healix.agent.observation.fulltrace;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletenessLedgerTest {

    private final CompletenessLedger ledger = new CompletenessLedger();

    @Test
    void singleExpectWithSuccessEvidenceIsComplete() {
        ledger.open("t1");
        assertEquals(
                LedgerRegisterOutcome.ACCEPTED,
                ledger.expect("t1", LedgerEventKind.EVENT, "e1"));
        assertEquals(
                LedgerRegisterOutcome.ACCEPTED,
                ledger.evidence("t1", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS));
        TraceCompletenessView v = ledger.reconcile("t1");
        assertEquals(CompletenessStatus.COMPLETE, v.status());
        assertTrue(v.reasons().isEmpty());
    }

    @Test
    void multipleExpectsAllSuccessIsComplete() {
        ledger.open("t2");
        ledger.expect("t2", LedgerEventKind.EVENT, "a");
        ledger.expect("t2", LedgerEventKind.EVENT, "b");
        ledger.expect("t2", LedgerEventKind.SPAN, "s1");
        ledger.evidence("t2", LedgerEventKind.EVENT, "a", EvidenceOutcome.SUCCESS);
        ledger.evidence("t2", LedgerEventKind.EVENT, "b", EvidenceOutcome.SUCCESS);
        ledger.markSpanClosed("t2", "s1", EvidenceOutcome.SUCCESS);
        TraceCompletenessView v = ledger.reconcile("t2");
        assertEquals(CompletenessStatus.COMPLETE, v.status());
    }

    @Test
    void missingEvidenceMustNotBeComplete() {
        ledger.open("t3");
        ledger.expect("t3", LedgerEventKind.EVENT, "e1");
        TraceCompletenessView v = ledger.reconcile("t3");
        assertNotEquals(CompletenessStatus.COMPLETE, v.status());
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.MISSING_DETAIL));
    }

    @Test
    void headerCommittedWithDetailsPendingIsPartial() {
        ledger.open("t4");
        ledger.markHeaderCommitted("t4");
        TraceCompletenessView v = ledger.reconcile("t4");
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.DETAILS_PENDING));
        assertTrue(v.detailsPending());
        assertTrue(v.headerCommitted());
    }

    @Test
    void detailSuccessAfterPendingCanComplete() {
        ledger.open("t5");
        ledger.expect("t5", LedgerEventKind.EVENT, "root");
        ledger.evidence("t5", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.markHeaderCommitted("t5");
        assertEquals(CompletenessStatus.PARTIAL, ledger.reconcile("t5").status());

        assertEquals(
                LedgerRegisterOutcome.ACCEPTED,
                ledger.markDetailResult("t5", "d1", EvidenceOutcome.SUCCESS));
        TraceCompletenessView v = ledger.reconcile("t5");
        assertEquals(CompletenessStatus.COMPLETE, v.status());
        assertFalse(v.hasReason(CompletenessReasonCode.DETAILS_PENDING));
        assertFalse(v.detailsPending());
    }

    @Test
    void detailWriteFailedIsPartial() {
        ledger.open("t6");
        ledger.markHeaderCommitted("t6");
        ledger.markDetailResult("t6", "d1", EvidenceOutcome.FAILED);
        TraceCompletenessView v = ledger.reconcile("t6");
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.WRITE_FAILED));
        assertTrue(v.sealed());
    }

    @Test
    void writeUncertainIsUnknown() {
        ledger.open("t7");
        ledger.markHeaderCommitted("t7");
        ledger.markDetailResult("t7", "d1", EvidenceOutcome.UNCERTAIN);
        TraceCompletenessView v = ledger.reconcile("t7");
        assertEquals(CompletenessStatus.UNKNOWN, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.WRITE_UNCERTAIN));
    }

    @Test
    void openSpanBlocksComplete() {
        ledger.open("t8");
        ledger.expect("t8", LedgerEventKind.EVENT, "root");
        ledger.evidence("t8", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.expectSpanClose("t8", "span-1");
        TraceCompletenessView v = ledger.reconcile("t8");
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED));
    }

    @Test
    void spanCloseThenReconcileCanComplete() {
        ledger.open("t9");
        ledger.expect("t9", LedgerEventKind.EVENT, "root");
        ledger.evidence("t9", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.expectSpanClose("t9", "span-1");
        assertEquals(CompletenessStatus.PARTIAL, ledger.reconcile("t9").status());

        ledger.markSpanClosed("t9", "span-1", EvidenceOutcome.SUCCESS);
        TraceCompletenessView v = ledger.reconcile("t9");
        assertEquals(CompletenessStatus.COMPLETE, v.status());
        assertFalse(v.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED));
    }

    @Test
    void queueDroppedMustNotComplete() {
        ledger.open("t10");
        ledger.expect("t10", LedgerEventKind.EVENT, "root");
        ledger.evidence("t10", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.markQueueDropped("t10", "drop-1");
        TraceCompletenessView v = ledger.reconcile("t10");
        assertNotEquals(CompletenessStatus.COMPLETE, v.status());
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
    }

    @Test
    void contextLostIsUnknown() {
        ledger.open("t11");
        ledger.expect("t11", LedgerEventKind.EVENT, "root");
        ledger.evidence("t11", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.markContextLost("t11");
        TraceCompletenessView v = ledger.reconcile("t11");
        assertEquals(CompletenessStatus.UNKNOWN, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.CONTEXT_LOST));
        assertNotEquals(CompletenessStatus.COMPLETE, v.status());
    }

    @Test
    void ledgerLostIsUnknownAndCannotInferComplete() {
        ledger.open("t12");
        ledger.expect("t12", LedgerEventKind.EVENT, "root");
        ledger.evidence("t12", LedgerEventKind.EVENT, "root", EvidenceOutcome.SUCCESS);
        ledger.markLedgerLost("t12");
        TraceCompletenessView v = ledger.reconcile("t12");
        assertEquals(CompletenessStatus.UNKNOWN, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.LEDGER_LOST));
        assertTrue(v.ledgerLost());
        assertFalse(v.present());
        assertThrows(IllegalStateException.class, () -> ledger.expect("t12", LedgerEventKind.EVENT, "x"));

        TraceCompletenessView missing = ledger.query("never-opened");
        assertEquals(CompletenessStatus.UNKNOWN, missing.status());
        assertTrue(missing.hasReason(CompletenessReasonCode.LEDGER_LOST));
    }

    @Test
    void duplicateExpectIsIdempotent() {
        ledger.open("t13");
        assertEquals(
                LedgerRegisterOutcome.ACCEPTED,
                ledger.expect("t13", LedgerEventKind.EVENT, "e1"));
        assertEquals(
                LedgerRegisterOutcome.DUPLICATE,
                ledger.expect("t13", LedgerEventKind.EVENT, "e1"));
        assertEquals(1, ledger.query("t13").expectCount());
    }

    @Test
    void duplicateEvidenceIsIdempotent() {
        ledger.open("t14");
        ledger.expect("t14", LedgerEventKind.EVENT, "e1");
        assertEquals(
                LedgerRegisterOutcome.ACCEPTED,
                ledger.evidence("t14", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS));
        assertEquals(
                LedgerRegisterOutcome.DUPLICATE,
                ledger.evidence("t14", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS));
        assertEquals(1, ledger.query("t14").evidenceCount());
    }

    @Test
    void conflictingEvidenceDoesNotOverwrite() {
        ledger.open("t15");
        ledger.expect("t15", LedgerEventKind.EVENT, "e1");
        ledger.evidence("t15", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS);
        assertEquals(
                LedgerRegisterOutcome.CONFLICT,
                ledger.evidence("t15", LedgerEventKind.EVENT, "e1", EvidenceOutcome.FAILED));
        TraceCompletenessView v = ledger.reconcile("t15");
        assertEquals(CompletenessStatus.COMPLETE, v.status());
        assertFalse(v.hasReason(CompletenessReasonCode.CORE_FAILED));
    }

    @Test
    void concurrentExpectAndEvidenceStayConsistent() throws Exception {
        ledger.open("t16");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger acceptedExpect = new AtomicInteger();
        AtomicInteger acceptedEvidence = new AtomicInteger();
        try {
            List<Callable<Void>> tasks = new ArrayList<>();
            for (int i = 0; i < 50; i++) {
                final int n = i;
                tasks.add(() -> {
                    LedgerRegisterOutcome eo =
                            ledger.expect("t16", LedgerEventKind.EVENT, "e-" + n);
                    if (eo == LedgerRegisterOutcome.ACCEPTED) {
                        acceptedExpect.incrementAndGet();
                    }
                    LedgerRegisterOutcome ev =
                            ledger.evidence(
                                    "t16", LedgerEventKind.EVENT, "e-" + n, EvidenceOutcome.SUCCESS);
                    if (ev == LedgerRegisterOutcome.ACCEPTED) {
                        acceptedEvidence.incrementAndGet();
                    }
                    // 故意重复
                    ledger.expect("t16", LedgerEventKind.EVENT, "e-" + n);
                    ledger.evidence("t16", LedgerEventKind.EVENT, "e-" + n, EvidenceOutcome.SUCCESS);
                    return null;
                });
            }
            for (Future<Void> f : pool.invokeAll(tasks)) {
                f.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(50, acceptedExpect.get());
        assertEquals(50, acceptedEvidence.get());
        TraceCompletenessView v = ledger.reconcile("t16");
        assertEquals(50, v.expectCount());
        assertEquals(50, v.evidenceCount());
        assertEquals(CompletenessStatus.COMPLETE, v.status());
    }

    @Test
    void repeatedReconcileIsStable() {
        ledger.open("t17");
        ledger.expect("t17", LedgerEventKind.EVENT, "e1");
        ledger.evidence("t17", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS);
        TraceCompletenessView a = ledger.reconcile("t17");
        TraceCompletenessView b = ledger.reconcile("t17");
        TraceCompletenessView c = ledger.reconcile("t17");
        assertEquals(CompletenessStatus.COMPLETE, a.status());
        assertEquals(a.status(), b.status());
        assertEquals(b.status(), c.status());
        assertEquals(a.reasons(), b.reasons());
    }

    @Test
    void sealedPartialDoesNotUpgradeToCompleteOnLateEvidence() {
        ledger.open("t18");
        ledger.expect("t18", LedgerEventKind.EVENT, "early");
        ledger.evidence("t18", LedgerEventKind.EVENT, "early", EvidenceOutcome.SUCCESS);
        ledger.expect("t18", LedgerEventKind.EVENT, "late");
        TraceCompletenessView before = ledger.reconcile("t18");
        assertEquals(CompletenessStatus.PARTIAL, before.status());
        assertTrue(before.hasReason(CompletenessReasonCode.MISSING_DETAIL));

        ledger.seal("t18");
        ledger.evidence("t18", LedgerEventKind.EVENT, "late", EvidenceOutcome.SUCCESS);
        TraceCompletenessView after = ledger.reconcile("t18");
        assertEquals(CompletenessStatus.PARTIAL, after.status());
        assertTrue(after.sealed());
        assertNotEquals(CompletenessStatus.COMPLETE, after.status());
    }

    @Test
    void differentTracesAreIsolated() {
        ledger.open("ta");
        ledger.open("tb");
        ledger.expect("ta", LedgerEventKind.EVENT, "e1");
        ledger.evidence("ta", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS);
        ledger.expect("tb", LedgerEventKind.EVENT, "e1");
        ledger.markQueueDropped("tb", "d1");

        assertEquals(CompletenessStatus.COMPLETE, ledger.reconcile("ta").status());
        TraceCompletenessView vb = ledger.reconcile("tb");
        assertEquals(CompletenessStatus.PARTIAL, vb.status());
        assertTrue(vb.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
        assertTrue(vb.hasReason(CompletenessReasonCode.MISSING_DETAIL));
    }

    @Test
    void multipleReasonsCoexistWithCorrectPrimaryStatus() {
        ledger.open("t20");
        ledger.markHeaderCommitted("t20");
        ledger.expectSpanClose("t20", "s1");
        ledger.markQueueDropped("t20", "drop");
        ledger.addReason("t20", CompletenessReasonCode.SHUTDOWN_DISCARD);

        TraceCompletenessView v = ledger.reconcile("t20");
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.DETAILS_PENDING));
        assertTrue(v.hasReason(CompletenessReasonCode.SPAN_NOT_CLOSED));
        assertTrue(v.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
        assertTrue(v.hasReason(CompletenessReasonCode.SHUTDOWN_DISCARD));

        // UNKNOWN 优先于 PARTIAL
        ledger.open("t20u");
        ledger.expect("t20u", LedgerEventKind.EVENT, "e");
        ledger.addReason("t20u", CompletenessReasonCode.LEGACY);
        ledger.addReason("t20u", CompletenessReasonCode.MISSING_DETAIL);
        TraceCompletenessView u = ledger.reconcile("t20u");
        assertEquals(CompletenessStatus.UNKNOWN, u.status());
        assertTrue(u.hasReason(CompletenessReasonCode.LEGACY));
    }

    @Test
    void unknownNeverAutoDegradesToComplete() {
        ledger.open("t21");
        ledger.addReason("t21", CompletenessReasonCode.WRITE_UNCERTAIN);
        ledger.expect("t21", LedgerEventKind.EVENT, "e1");
        ledger.evidence("t21", LedgerEventKind.EVENT, "e1", EvidenceOutcome.SUCCESS);
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("t21").status());
        assertEquals(CompletenessStatus.UNKNOWN, ledger.reconcile("t21").status());
    }

    @Test
    void businessSuccessDoesNotClearObservationFailure() {
        ledger.open("t22");
        ledger.expect("t22", LedgerEventKind.EVENT, "biz-ok");
        ledger.evidence("t22", LedgerEventKind.EVENT, "biz-ok", EvidenceOutcome.SUCCESS);
        ledger.markQueueDropped("t22", "q1");
        // 再登记更多成功证据
        ledger.expect("t22", LedgerEventKind.EVENT, "more");
        ledger.evidence("t22", LedgerEventKind.EVENT, "more", EvidenceOutcome.SUCCESS);
        TraceCompletenessView v = ledger.reconcile("t22");
        assertEquals(CompletenessStatus.PARTIAL, v.status());
        assertTrue(v.hasReason(CompletenessReasonCode.QUEUE_DROPPED));
    }
}
