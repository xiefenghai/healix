package com.healix.obs;

import com.healix.agent.observation.DetailSampleStrategy;

/**
 * 成功明细恒尝试入 sample 队列（Bounded Full Attempt / D13 ON 测试用）。
 *
 * <p>不得作为生产默认策略；生产默认见 {@link NeverSampleSuccessDetails}。
 */
public final class AlwaysSampleSuccessDetails implements DetailSampleStrategy {

    public static final AlwaysSampleSuccessDetails INSTANCE = new AlwaysSampleSuccessDetails();

    private AlwaysSampleSuccessDetails() {}

    @Override
    public boolean sampleSuccessDetail(String traceId) {
        return true;
    }
}
