package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DetailSampleStrategyTest {

    @Test
    void probeIsStableAndHitsTenPercent() {
        TenPercentProbe probe = new TenPercentProbe();
        int sampled = 0;
        for (int i = 0; i < 1000; i++) {
            String traceId = "trace-" + i;
            boolean first = probe.sampleSuccessDetail(traceId);
            boolean second = probe.sampleSuccessDetail(traceId);
            assertEquals(first, second);
            if (first) {
                sampled++;
            }
        }
        assertEquals(100, sampled);
    }

    @Test
    void kernelLeavesUnsampledDetailOutOfQueue() {
        ObservationKernel kernel = new ObservationKernel(new SettableClock(), new CountingTxn(), new RecordingDetailSink());
        TenPercentProbe probe = new TenPercentProbe();
        assertEquals(QueueOfferStatus.NOT_SAMPLED, kernel.offerSuccessDetail("trace-1", "d", probe).status());
        assertEquals(QueueOfferStatus.ACCEPTED, kernel.offerSuccessDetail("trace-10", "d", probe).status());
        assertEquals(1, kernel.sampleQueueDepth());
        assertTrue(kernel.offerCore("trace-1").accepted());
    }

    /**
     * 只活在测试里。用序号整除，不用哈希。
     * 生产采样算法尚未确认，不能把这个类挪进 main。
     */
    static final class TenPercentProbe implements DetailSampleStrategy {
        @Override
        public boolean sampleSuccessDetail(String traceId) {
            int suffix = Integer.parseInt(traceId.substring(traceId.lastIndexOf('-') + 1));
            return suffix % 10 == 0;
        }
    }
}
