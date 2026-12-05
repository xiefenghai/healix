package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ObservationStagingTest {

    @Test
    void stagingOverflowDoesNotEnterStoreOrCountAsCoreDrop() {
        Harness harness = Harness.create();
        fillStaging(harness.kernel, ObservationLimits.STAGING_CAPACITY);
        assertEquals(ObservationLimits.STAGING_CAPACITY, harness.kernel.stagingCount());
        long coreDropped = harness.kernel.counters().withoutHeaderCoreDropped();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-overflow", "extra");
        harness.kernel.tick();
        assertEquals(ObservationLimits.STAGING_CAPACITY, harness.kernel.stagingCount());
        assertEquals(1, harness.kernel.counters().stagingOverflow());
        assertEquals(coreDropped, harness.kernel.counters().withoutHeaderCoreDropped());
        assertEquals(0, harness.kernel.counters().stateMapFull());
        assertFalse(harness.sink.inserted("trace-overflow", "extra"));
        assertEquals(0, harness.kernel.counters().queueDroppedSample());
    }

    @Test
    void droppedHeaderDiscardsDetailsOnlyAsCoreDropped() {
        Harness harness = Harness.create();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "staged");
        harness.kernel.tick();
        assertEquals(TracePhase.UNRESOLVED, harness.kernel.phase("trace-a").orElseThrow());
        for (int i = 0; i < ObservationLimits.CORE_QUEUE_CAPACITY; i++) {
            assertTrue(harness.kernel.offerCore("filler-" + i).accepted());
        }
        assertEquals(QueueOfferStatus.REJECTED_FULL, harness.kernel.offerCore("trace-a").status());
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "later");
        harness.kernel.tick();
        assertEquals(TracePhase.DROPPED, harness.kernel.phase("trace-a").orElseThrow());
        assertEquals(2, harness.kernel.counters().withoutHeaderCoreDropped());
        assertEquals(0, harness.kernel.counters().stateMapFull());
        assertEquals(0, harness.kernel.counters().stagingOverflow());
        assertEquals(0, harness.kernel.counters().headerWaitTimeout());
        assertEquals(0, harness.kernel.counters().lateAfterWindow());
        assertFalse(harness.sink.inserted("trace-a", "staged"));
        assertFalse(harness.sink.inserted("trace-a", "later"));
    }

    @Test
    void failedTransactionDiscardsOnlyAsCoreTxnFailed() {
        Harness harness = Harness.create();
        harness.txn.failAll();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "d1");
        harness.kernel.tick();
        assertTrue(harness.kernel.offerCore("trace-a").accepted());
        harness.kernel.tick();
        assertEquals(TracePhase.FAILED, harness.kernel.phase("trace-a").orElseThrow());
        assertEquals(1, harness.kernel.counters().withoutHeaderTxnFailed());
        assertEquals(0, harness.kernel.counters().withoutHeaderCoreDropped());
        assertEquals(0, harness.kernel.counters().stateMapFull());
        assertTrue(harness.sink.inserted.isEmpty());
    }

    @Test
    void headerWaitTimeoutDoesNotInsertOrRecreateState() {
        Harness harness = Harness.create();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "d1");
        harness.kernel.tick();
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS);
        harness.kernel.tick();
        assertEquals(1, harness.kernel.counters().headerWaitTimeout());
        assertTrue(harness.sink.inserted.isEmpty());
        assertTrue(harness.kernel.phase("trace-a").isEmpty());
        assertTrue(harness.kernel.expiryMarked("trace-a"));
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "late");
        harness.kernel.tick();
        assertEquals(1, harness.kernel.counters().lateAfterWindow());
        assertEquals(0, harness.kernel.counters().stateMapFull());
        assertTrue(harness.kernel.phase("trace-a").isEmpty());
        assertFalse(harness.sink.inserted("trace-a", "late"));
    }

    @Test
    void shutdownDiscardsStagingWithoutInsertOrBackfill() {
        Harness harness = Harness.create();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "d1");
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "d2");
        harness.kernel.tick();
        harness.kernel.shutdown();
        assertEquals(2, harness.kernel.counters().shutdown());
        assertEquals(0, harness.kernel.stagingCount());
        assertTrue(harness.sink.inserted.isEmpty());
        assertEquals(0, harness.txn.attempts.getOrDefault("trace-a", 0));
        harness.kernel.tick();
        assertTrue(harness.sink.inserted.isEmpty());
        assertEquals(QueueOfferStatus.REJECTED_SHUTDOWN, harness.kernel.offerCore("trace-a").status());
        assertEquals(0, harness.kernel.counters().queueDroppedCore());
    }

    @Test
    void committedDetailIsInsertedOnceAndReplayDoesNotOpenAnotherState() {
        Harness harness = Harness.create();
        ObservationTestSupport.offerSampled(harness.kernel, "trace-a", "d1");
        assertTrue(harness.kernel.offerCore("trace-a").accepted());
        harness.kernel.tick();
        assertEquals(TracePhase.COMMITTED, harness.kernel.phase("trace-a").orElseThrow());
        assertTrue(harness.sink.inserted("trace-a", "d1"));
        assertTrue(harness.kernel.offerCore("trace-a").accepted());
        harness.kernel.tick();
        assertEquals(2, harness.txn.attempts.get("trace-a"));
        assertEquals(1, harness.kernel.stateCount());
        assertEquals(1, harness.sink.inserted.size());
    }

    @Test
    void fullStateMapDoesNotEvictLiveCommitted() {
        Harness harness = Harness.create();
        ObservationTestSupport.commitTraces(harness.kernel, "live-", ObservationLimits.STATE_CAPACITY);
        assertEquals(ObservationLimits.STATE_CAPACITY, harness.kernel.stateCount());
        assertTrue(harness.kernel.offerCore("new-trace").accepted());
        harness.kernel.tick();
        assertEquals(ObservationLimits.STATE_CAPACITY, harness.kernel.stateCount());
        assertEquals(TracePhase.COMMITTED, harness.kernel.phase("live-0").orElseThrow());
        assertTrue(harness.kernel.phase("new-trace").isEmpty());
        assertTrue(harness.kernel.rejected("new-trace"));
        harness.clock.advance(ObservationLimits.WINDOW_MILLIS - 1);
        harness.kernel.tick();
        assertEquals(TracePhase.COMMITTED, harness.kernel.phase("live-0").orElseThrow());
    }

    private static void fillStaging(ObservationKernel kernel, int count) {
        int done = 0;
        while (done < count) {
            int room = ObservationLimits.SAMPLE_QUEUE_CAPACITY - kernel.sampleQueueDepth();
            int batch = Math.min(room, count - done);
            for (int i = 0; i < batch; i++) {
                ObservationTestSupport.offerSampled(kernel, "held", "d" + (done + i));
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
