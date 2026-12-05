package com.healix.agent.observation;

/**
 * 成功明细的采样策略。
 *
 * <p>哈希算法尚未确认。本接口不提供默认实现，避免把某一种算法写成生产契约。
 * 同一个 traceId 的返回值必须稳定。未抽中的 Trace 仍可以单独提交核心头。
 */
@FunctionalInterface
public interface DetailSampleStrategy {

    boolean sampleSuccessDetail(String traceId);
}
