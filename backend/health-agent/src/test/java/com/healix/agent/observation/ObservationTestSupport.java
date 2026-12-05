package com.healix.agent.observation;

final class ObservationTestSupport {

    static final DetailSampleStrategy ALL = traceId -> true;

    private ObservationTestSupport() {}

    static void commitTraces(ObservationKernel kernel, String prefix, int count) {
        int done = 0;
        while (done < count) {
            int batch = Math.min(ObservationLimits.CORE_QUEUE_CAPACITY, count - done);
            for (int i = 0; i < batch; i++) {
                QueueOfferResult result = kernel.offerCore(prefix + (done + i));
                if (!result.accepted()) {
                    throw new AssertionError("core offer rejected at " + (done + i) + ": " + result.status());
                }
            }
            kernel.tick();
            done += batch;
        }
    }

    static void offerSampled(ObservationKernel kernel, String traceId, String detailId) {
        QueueOfferResult result = kernel.offerSuccessDetail(traceId, detailId, ALL);
        if (!result.accepted()) {
            throw new AssertionError(result.status().name());
        }
    }
}
