package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AdmissionScenarioTest {

    @Test
    void a9StateMapFullStillCommitsAndDoesNotRestoreTrace() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "full-", ObservationLimits.STATE_CAPACITY);
        harness.clock.advance(100_000);
        assertTrue(harness.kernel.offerCore("A").accepted());
        ObservationTestSupport.offerSampled(harness.kernel, "A", "staged");
        ObservationTestSupport.offerSampled(harness.kernel, "A", "later");
        harness.kernel.tick();
        assertEquals(1, harness.txn.attempts.get("A"));
        assertEquals(2, harness.kernel.counters().stateMapFull());
        assertEquals(0, harness.kernel.counters().withoutHeaderCoreDropped());
        assertTrue(harness.kernel.phase("A").isEmpty());
        assertTrue(harness.sink.inserted.isEmpty());

        harness.clock.set(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertTrue(harness.kernel.phase("full-0").isEmpty());
        assertTrue(harness.kernel.rejected("A"));
        ObservationTestSupport.offerSampled(harness.kernel, "A", "after-slot");
        harness.kernel.tick();
        assertTrue(harness.kernel.phase("A").isEmpty());
        assertFalse(harness.sink.inserted("A", "after-slot"));
        assertEquals(1, harness.txn.attempts.get("A"));
        assertEquals(3, harness.kernel.counters().stateMapFull());
    }

    @Test
    void a10RejectionGateObservesBeforeAdmittingTraceA() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "full-", ObservationLimits.STATE_CAPACITY);
        offerDetails(harness.kernel, "rej-", ObservationLimits.REJECTION_CAPACITY + ObservationLimits.PENDING_REJECTION_CAPACITY);
        assertFalse(harness.kernel.rejectionGate());
        long before = harness.kernel.counters().stateMapFull();
        ObservationTestSupport.offerSampled(harness.kernel, "A", "first");
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionGate());
        assertFalse(harness.kernel.expiryGate());
        assertFalse(harness.kernel.rejected("A"));
        assertTrue(harness.kernel.phase("A").isEmpty());
        assertEquals(before + 1, harness.kernel.counters().stateMapFull());

        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionGate());
        assertTrue(harness.kernel.rejectionObservationActive());
        ObservationTestSupport.offerSampled(harness.kernel, "A", "second");
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionGate());
        assertTrue(harness.kernel.rejected("A"));
        assertTrue(harness.kernel.phase("A").isEmpty());
        assertFalse(harness.sink.inserted("A", "first"));
        assertFalse(harness.sink.inserted("A", "second"));
        assertEquals(before + 2, harness.kernel.counters().stateMapFull());
        assertFalse(harness.txn.attempts.containsKey("A"));
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertFalse(harness.kernel.rejectionGate());
        assertFalse(harness.sink.inserted("A", "second"));
        ObservationTestSupport.offerSampled(harness.kernel, "fresh", "d");
        harness.kernel.tick();
        assertEquals(TracePhase.UNRESOLVED, harness.kernel.phase("fresh").orElseThrow());
        assertTrue(harness.kernel.phase("A").isEmpty());
    }

    @Test
    void a11ExpiryWriteFailureDoesNotReregisterDuringObservation() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "g1-", ObservationLimits.STATE_CAPACITY - 1);
        harness.clock.advance(250_000);
        ObservationTestSupport.commitTraces(harness.kernel, "bridge-", 1);
        harness.clock.advance(50_000);
        harness.kernel.tick();
        assertEquals(ObservationLimits.EXPIRY_MARK_CAPACITY - 1, harness.kernel.expiryMarkCount());
        ObservationTestSupport.commitTraces(harness.kernel, "g2-", ObservationLimits.STATE_CAPACITY - 2);
        assertTrue(harness.kernel.offerCore("A").accepted());
        harness.kernel.tick();
        assertEquals(TracePhase.COMMITTED, harness.kernel.phase("A").orElseThrow());

        harness.clock.set(550_000);
        harness.kernel.tick();
        assertEquals(ObservationLimits.EXPIRY_MARK_CAPACITY, harness.kernel.expiryMarkCount());
        assertFalse(harness.kernel.expiryGate());
        assertEquals(TracePhase.COMMITTED, harness.kernel.phase("A").orElseThrow());

        harness.clock.set(600_000);
        ObservationTestSupport.offerSampled(harness.kernel, "A", "late");
        harness.kernel.tick();
        assertTrue(harness.kernel.expiryGate());
        assertFalse(harness.kernel.rejectionGate());
        assertFalse(harness.kernel.expiryMarked("A"));
        assertTrue(harness.kernel.phase("A").isEmpty());
        assertTrue(harness.kernel.expiryObservationActive());
        assertTrue(harness.kernel.rejected("A"));
        assertFalse(harness.sink.inserted("A", "late"));
        assertEquals(1, harness.txn.attempts.get("A"));
        assertEquals(1, harness.kernel.counters().stateMapFull());
        assertEquals(0, harness.kernel.counters().lateAfterWindow());
    }

    @Test
    void bothGatesStayClosedUntilEachObservationEnds() {
        Harness harness = Harness.create();
        armExpiryGate(harness);
        assertTrue(harness.kernel.expiryGate());
        assertFalse(harness.kernel.rejectionGate());
        offerCores(harness.kernel, "block-",
                ObservationLimits.REJECTION_CAPACITY + ObservationLimits.PENDING_REJECTION_CAPACITY + 1);
        assertTrue(harness.kernel.rejectionGate());
        assertTrue(harness.kernel.expiryGate());
        ObservationTestSupport.offerSampled(harness.kernel, "fresh", "d1");
        harness.kernel.tick();
        assertTrue(harness.kernel.phase("fresh").isEmpty());
        assertEquals(0, harness.sink.inserted.size());
    }

    @Test
    void rejectionObservationCancelsWhenStructuresFillAgain() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "full-", ObservationLimits.STATE_CAPACITY);
        offerDetails(harness.kernel, "rej-",
                ObservationLimits.REJECTION_CAPACITY + ObservationLimits.PENDING_REJECTION_CAPACITY);
        ObservationTestSupport.offerSampled(harness.kernel, "trip", "d");
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionGate());
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionObservationActive());
        offerDetails(harness.kernel, "again-",
                ObservationLimits.REJECTION_CAPACITY + ObservationLimits.PENDING_REJECTION_CAPACITY);
        ObservationTestSupport.offerSampled(harness.kernel, "overflow", "d");
        harness.kernel.tick();
        assertFalse(harness.kernel.rejectionObservationActive());
        assertTrue(harness.kernel.rejectionGate());
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertTrue(harness.kernel.rejectionGate());
        assertTrue(harness.kernel.rejectionObservationActive());
        ObservationTestSupport.offerSampled(harness.kernel, "still-blocked", "d");
        harness.kernel.tick();
        assertTrue(harness.kernel.phase("still-blocked").isEmpty());
        assertTrue(harness.kernel.rejected("still-blocked"));
    }

    @Test
    void fullMarksWithoutWriteFailureDoNotArmExpiryGate() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "m-", ObservationLimits.STATE_CAPACITY);
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertEquals(ObservationLimits.EXPIRY_MARK_CAPACITY, harness.kernel.expiryMarkCount());
        assertFalse(harness.kernel.expiryGate());
        assertEquals(0, harness.kernel.stateCount());
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertEquals(0, harness.kernel.expiryMarkCount());
        assertFalse(harness.kernel.expiryGate());
        ObservationTestSupport.offerSampled(harness.kernel, "fresh", "d1");
        harness.kernel.tick();
        assertEquals(TracePhase.UNRESOLVED, harness.kernel.phase("fresh").orElseThrow());
    }

    private static void armExpiryGate(Harness harness) {
        ObservationTestSupport.commitTraces(harness.kernel, "g1-", ObservationLimits.STATE_CAPACITY - 1);
        harness.clock.advance(250_000);
        ObservationTestSupport.commitTraces(harness.kernel, "bridge-", 1);
        harness.clock.advance(50_000);
        harness.kernel.tick();
        ObservationTestSupport.commitTraces(harness.kernel, "g2-", ObservationLimits.STATE_CAPACITY - 1);
        harness.clock.set(550_000);
        harness.kernel.tick();
        harness.clock.set(600_000);
        harness.kernel.tick();
        assertTrue(harness.kernel.expiryGate());
    }

    private static void offerDetails(ObservationKernel kernel, String prefix, int count) {
        int done = 0;
        while (done < count) {
            int room = ObservationLimits.SAMPLE_QUEUE_CAPACITY - kernel.sampleQueueDepth();
            int batch = Math.min(room, count - done);
            for (int i = 0; i < batch; i++) {
                ObservationTestSupport.offerSampled(kernel, prefix + (done + i), "d");
            }
            kernel.tick();
            done += batch;
        }
    }

    private static void offerCores(ObservationKernel kernel, String prefix, int count) {
        int done = 0;
        while (done < count) {
            int room = ObservationLimits.CORE_QUEUE_CAPACITY - kernel.coreQueueDepth();
            int batch = Math.min(room, count - done);
            for (int i = 0; i < batch; i++) {
                QueueOfferResult result = kernel.offerCore(prefix + (done + i));
                if (!result.accepted()) {
                    throw new AssertionError(result.status().name());
                }
            }
            kernel.tick();
            done += batch;
        }
    }

    private static final class Harness {
        final SettableClock clock = new SettableClock();
        final CountingTxn txn = new CountingTxn();
        final RecordingDetailSink sink = new RecordingDetailSink();
        final ObservationKernel kernel = new ObservationKernel(clock, txn, sink);

        static Harness create() {
            return new Harness();
        }
    }
}
