package com.healix.agent.observation;

/**
 * 明细写入替身。只有核心事务已经提交、且仍在 300 秒窗口内，内核才会调用 {@link #insert}。
 * 这里故意没有按 traceId 回查 Trace 头的方法。
 *
 * <p>{@link #abandon(String)}：入队后放弃写库，按 detailId 释放 Registry；不得记 WRITTEN，
 * 也不得当作 WRITE_UNCERTAIN（D16 / C1）。
 */
public interface DetailSink {

    void insert(String traceId, String detailId);

    /**
     * 放弃尚未写入的明细（staging 丢弃、队列 shutdown、相位拒绝等）。
     * 默认空实现；生产 Sink 须按 detailId 释放登记载荷。
     */
    default void abandon(String detailId) {
        // optional
    }
}
