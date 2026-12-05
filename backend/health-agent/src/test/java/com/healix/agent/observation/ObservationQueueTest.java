package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class ObservationQueueTest {

    @Test
    void threeQueuesDoNotShareCapacity() {
        ObservationKernel kernel = newKernel();
        for (int i = 0; i < ObservationLimits.SAMPLE_QUEUE_CAPACITY; i++) {
            assertTrue(kernel.offerSuccessDetail("s" + i, "d" + i, ObservationTestSupport.ALL).accepted());
        }
        assertEquals(QueueOfferStatus.REJECTED_FULL,
                kernel.offerSuccessDetail("s-extra", "d-extra", ObservationTestSupport.ALL).status());
        assertEquals(1, kernel.counters().queueDroppedSample());
        assertEquals(0, kernel.counters().queueDroppedCore());
        assertEquals(0, kernel.counters().queueDroppedKeep());

        assertTrue(kernel.offerCore("core-1").accepted());
        assertTrue(kernel.offerKeepDetail("keep-1", "kd-1").accepted());
        assertEquals(ObservationLimits.SAMPLE_QUEUE_CAPACITY, kernel.sampleQueueDepth());
        assertEquals(1, kernel.coreQueueDepth());
        assertEquals(1, kernel.keepQueueDepth());
    }

    @Test
    void fullCoreQueueDoesNotTakeKeepOrSampleSlots() {
        ObservationKernel kernel = newKernel();
        for (int i = 0; i < ObservationLimits.CORE_QUEUE_CAPACITY; i++) {
            assertTrue(kernel.offerCore("c" + i).accepted());
        }
        QueueOfferResult rejected = kernel.offerCore("overflow");
        assertEquals(QueueOfferStatus.REJECTED_FULL, rejected.status());
        assertEquals(QueueKind.CORE, rejected.kind());
        assertEquals(1, kernel.counters().queueDroppedCore());
        assertTrue(kernel.offerSuccessDetail("still-sample", "d", ObservationTestSupport.ALL).accepted());
        assertTrue(kernel.offerKeepDetail("still-keep", "d").accepted());
        assertEquals(0, kernel.counters().queueDroppedSample());
        assertEquals(0, kernel.counters().queueDroppedKeep());
    }

    @Test
    void fullKeepQueueDoesNotTakeCoreSlots() {
        ObservationKernel kernel = newKernel();
        for (int i = 0; i < ObservationLimits.KEEP_QUEUE_CAPACITY; i++) {
            assertTrue(kernel.offerKeepDetail("k" + i, "d" + i).accepted());
        }
        assertEquals(QueueOfferStatus.REJECTED_FULL, kernel.offerKeepDetail("k-extra", "d").status());
        assertEquals(1, kernel.counters().queueDroppedKeep());
        assertTrue(kernel.offerCore("core-still").accepted());
        assertEquals(0, kernel.counters().queueDroppedCore());
    }

    @Test
    void fullOfferReturnsWithoutWaiting() {
        ObservationKernel kernel = newKernel();
        for (int i = 0; i < ObservationLimits.CORE_QUEUE_CAPACITY; i++) {
            kernel.offerCore("c" + i);
        }
        assertTimeoutPreemptively(Duration.ofMillis(200), () -> {
            for (int i = 0; i < 20; i++) {
                assertEquals(QueueOfferStatus.REJECTED_FULL, kernel.offerCore("late-" + i).status());
            }
        });
        assertEquals(20, kernel.counters().queueDroppedCore());
    }

    @Test
    void notSampledDetailSkipsQueueButCoreHeaderStillEnters() {
        DetailSampleStrategy reject = traceId -> false;
        ObservationKernel kernel = newKernel();
        QueueOfferResult detail = kernel.offerSuccessDetail("trace-a", "d1", reject);
        assertEquals(QueueOfferStatus.NOT_SAMPLED, detail.status());
        assertEquals(0, kernel.sampleQueueDepth());
        assertEquals(0, kernel.counters().queueDroppedSample());
        assertTrue(kernel.offerCore("trace-a").accepted());
        assertEquals(1, kernel.coreQueueDepth());
    }

    private static ObservationKernel newKernel() {
        return new ObservationKernel(new SettableClock(), new CountingTxn(), new RecordingDetailSink());
    }
}
