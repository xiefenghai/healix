package com.healix.obs;

import com.healix.agent.observation.DetailSampleStrategy;

/**
 * 成功明细不采样（D13 OFF / {@code CollectionProfile.offV1} 等价策略）。
 *
 * <p>生产默认经 {@link com.healix.obs.collection.CollectionPolicy} 注入，不再由 Runtime 裸硬编码本单例。
 * 非成功明细仍走 keep 队列，不受本策略影响。
 */
public final class NeverSampleSuccessDetails implements DetailSampleStrategy {

    public static final NeverSampleSuccessDetails INSTANCE = new NeverSampleSuccessDetails();

    private NeverSampleSuccessDetails() {}

    @Override
    public boolean sampleSuccessDetail(String traceId) {
        return false;
    }
}
