package com.healix.obs.perf.modem;

/**
 * Mode-M 健康快照。
 *
 * @param status UP / DOWN
 * @param mode 固定 {@code M}
 * @param pipelineReady Pipeline 是否可 tick
 * @param coreStoreReady 内存 core store 是否可用
 * @param detailStoreReady 内存 detail store 是否可用
 * @param detailSinkClosed Sink 是否已关闭
 * @param detailWritten 已写入内存的明细条数（≠ 生产 WRITTEN）
 * @param message 人类可读说明
 */
public record ModeMHealth(
        String status,
        String mode,
        boolean pipelineReady,
        boolean coreStoreReady,
        boolean detailStoreReady,
        boolean detailSinkClosed,
        int detailWritten,
        String message) {

    public boolean up() {
        return "UP".equals(status);
    }
}
