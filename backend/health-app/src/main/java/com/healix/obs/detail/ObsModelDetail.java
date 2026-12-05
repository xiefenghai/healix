package com.healix.obs.detail;

import java.time.LocalDateTime;

/**
 * 模型调用明细。同一 {@code modelCallId} 可乱序到达；非 null 字段覆盖，null 不擦除。
 */
public record ObsModelDetail(
        String detailId,
        String traceId,
        LocalDateTime traceStartTime,
        String modelCallId,
        String spanId,
        String providerCode,
        String modelCode,
        String source,
        Integer promptTokens,
        Integer completionTokens,
        Integer totalTokens,
        Long durationMs,
        String status,
        String errorCode,
        Integer retryCount
) implements ObsDetailPayload {

    public ObsModelDetail {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (traceStartTime == null) {
            throw new IllegalArgumentException("traceStartTime required");
        }
        if (modelCallId == null || modelCallId.isBlank()) {
            throw new IllegalArgumentException("modelCallId required");
        }
    }

    @Override
    public ObsDetailKind kind() {
        return ObsDetailKind.MODEL;
    }
}
