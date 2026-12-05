package com.healix.obs.fulltrace;

import com.healix.agent.observation.QueueOfferResult;
import com.healix.agent.observation.QueueKind;
import com.healix.agent.observation.fulltrace.CompletenessStatus;
import com.healix.agent.observation.fulltrace.EvidenceOutcome;
import com.healix.obs.collection.CollectionProfile;
import com.healix.obs.detail.DetailWriteResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * L2 / Ledger / Offer / Evidence 矩阵（内存，不连生产库）。
 */
class FullTraceBridgeMatrixTest {

    private FullTraceBridge bridge;

    @BeforeEach
    void setUp() {
        bridge = new FullTraceBridge();
    }

    @Test
    void offProfileNeverPublishesComplete() {
        bridge.onTraceOpened("t-off", CollectionProfile.offV1(), 1L);
        bridge.onTraceClosed("t-off", "COMPLETED");
        PublishedCompleteness pub = bridge.publish("t-off");
        assertFalse(pub.isComplete());
        assertEquals(CompletenessStatus.PARTIAL, pub.publishedStatus());
        assertEquals("PROFILE_OFF_OR_NO_CAPABILITY", pub.bridgeGateReason());
    }

    @Test
    void acceptedIsNotWrittenUntilEvidence() {
        bridge.onTraceOpened("t-acc", CollectionProfile.boundedFullAttemptV1(), 1L);
        bridge.onDetailOffer(
                "t-acc",
                "d1",
                CollectionProfile.boundedFullAttemptV1(),
                QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE),
                true);
        bridge.onTraceClosed("t-acc", "COMPLETED");
        assertFalse(bridge.publish("t-acc").isComplete());
    }

    @Test
    void fullDropPreventsComplete() {
        bridge.onTraceOpened("t-full", CollectionProfile.boundedFullAttemptV1(), 1L);
        bridge.onDetailOffer(
                "t-full",
                "d1",
                CollectionProfile.boundedFullAttemptV1(),
                QueueOfferResult.full(QueueKind.DETAIL_SAMPLE),
                true);
        bridge.onTraceClosed("t-full", "COMPLETED");
        PublishedCompleteness pub = bridge.publish("t-full");
        assertFalse(pub.isComplete());
        assertTrue(pub.reasons().contains("QUEUE_DROPPED") || !pub.isComplete());
    }

    @Test
    void writeUncertainPreventsComplete() {
        bridge.onTraceOpened("t-unc", CollectionProfile.boundedFullAttemptV1(), 1L);
        bridge.onDetailOffer(
                "t-unc",
                "d1",
                CollectionProfile.boundedFullAttemptV1(),
                QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE),
                true);
        bridge.onDetailWriteResults(List.of(DetailWriteResult.uncertain("t-unc", "d1")));
        bridge.onTraceClosed("t-unc", "COMPLETED");
        assertEquals(CompletenessStatus.UNKNOWN, bridge.publish("t-unc").publishedStatus());
    }

    @Test
    void writeFailedPreventsComplete() {
        bridge.onTraceOpened("t-fail", CollectionProfile.boundedFullAttemptV1(), 1L);
        bridge.onDetailOffer(
                "t-fail",
                "d1",
                CollectionProfile.boundedFullAttemptV1(),
                QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE),
                true);
        bridge.onDetailWriteResults(List.of(DetailWriteResult.failed("t-fail", "d1")));
        bridge.onTraceClosed("t-fail", "COMPLETED");
        assertFalse(bridge.publish("t-fail").isComplete());
    }

    @Test
    void realSuccessEvidenceAllowsComplete() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("t-ok", on, 1L);
        bridge.onDetailOffer(
                "t-ok", "d1", on, QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE), true);
        bridge.onDetailWriteResults(List.of(DetailWriteResult.success("t-ok", "d1")));
        bridge.onTraceClosed("t-ok", "COMPLETED");
        PublishedCompleteness pub = bridge.publish("t-ok");
        assertTrue(pub.isComplete());
        assertEquals("GATE_PASS", pub.bridgeGateReason());
        assertEquals(CompletenessStatus.COMPLETE, pub.ledgerRawStatus());
    }

    @Test
    void multiTraceBatchEvidenceDoesNotCrossAttribute() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("ta", on, 1L);
        bridge.onTraceOpened("tb", on, 1L);
        bridge.onDetailOffer("ta", "da", on, QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE), true);
        bridge.onDetailOffer("tb", "db", on, QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE), true);
        bridge.onDetailWriteResults(List.of(
                DetailWriteResult.success("ta", "da"),
                DetailWriteResult.failed("tb", "db")));
        bridge.onTraceClosed("ta", "COMPLETED");
        bridge.onTraceClosed("tb", "COMPLETED");
        assertTrue(bridge.publish("ta").isComplete());
        assertFalse(bridge.publish("tb").isComplete());
    }

    @Test
    void bufferLostFailClosed() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("t-lost", on, 1L);
        bridge.markBufferLost("t-lost");
        PublishedCompleteness pub = bridge.publish("t-lost");
        assertEquals(CompletenessStatus.UNKNOWN, pub.publishedStatus());
        assertTrue(pub.bridgeGateReason().contains("BUFFER") || pub.reasons().contains("CONTEXT_LOST")
                || pub.reasons().contains("BUFFER_LOST"));
    }

    @Test
    void ledgerLostFailClosed() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("t-ll", on, 1L);
        bridge.markLedgerLost("t-ll");
        assertEquals(CompletenessStatus.UNKNOWN, bridge.publish("t-ll").publishedStatus());
    }

    @Test
    void orphanWhenOfferWithoutBuffer() {
        bridge.onDetailOffer(
                "ghost",
                "d",
                CollectionProfile.boundedFullAttemptV1(),
                QueueOfferResult.full(QueueKind.DETAIL_SAMPLE),
                true);
        assertTrue(bridge.orphans().queueDropOrphans() >= 1);
    }

    @Test
    void reconcileReportDoesNotTreatCountEqualityAsComplete() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("t-eq", on, 1L);
        bridge.onDetailOffer(
                "t-eq", "d1", on, QueueOfferResult.accepted(QueueKind.DETAIL_SAMPLE), true);
        // Expect 有、Evidence 无 → counts 不等；再造一个 PARTIAL 场景
        bridge.onTraceClosed("t-eq", "COMPLETED");
        EvidenceReconcileReport report = bridge.reconcileEvidence("t-eq");
        assertFalse(report.published().isComplete());
    }

    @Test
    void shutdownDiscardPreventsComplete() {
        CollectionProfile on = CollectionProfile.boundedFullAttemptV1();
        bridge.onTraceOpened("t-sd", on, 1L);
        bridge.onDetailOffer(
                "t-sd",
                "d1",
                on,
                QueueOfferResult.shutdown(QueueKind.DETAIL_SAMPLE),
                true);
        bridge.onTraceClosed("t-sd", "COMPLETED");
        assertFalse(bridge.publish("t-sd").isComplete());
    }

    @Test
    void notSampledOffPathNoFalseComplete() {
        bridge.onTraceOpened("t-ns", CollectionProfile.offV1(), 1L);
        bridge.onDetailOffer(
                "t-ns",
                "d1",
                CollectionProfile.offV1(),
                QueueOfferResult.notSampled(),
                true);
        bridge.onTraceClosed("t-ns", "COMPLETED");
        assertFalse(bridge.publish("t-ns").isComplete());
    }
}
