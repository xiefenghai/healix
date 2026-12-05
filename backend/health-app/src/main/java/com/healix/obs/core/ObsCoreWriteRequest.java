package com.healix.obs.core;

import java.time.LocalDateTime;

/**
 * 核心事务写入载荷。Token 三字段由调用方按已签收契约填好；本写入器不做 Token 合成。
 */
public record ObsCoreWriteRequest(
        String traceId,
        String executionId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        String tenantId,
        String orgId,
        String agentType,
        String sessionId,
        String accountId,
        String peopleId,
        String staffId,
        String requestSummary,
        long durationMs,
        String status,
        String abortReason,
        String errorCode,
        String errorMessage,
        boolean detailSampled,
        Integer tokenPrompt,
        Integer tokenCompletion,
        Integer tokenTotal,
        boolean tokenComplete,
        int modelCallCount,
        int toolCallCount,
        String infraTraceId
) {
    public ObsCoreWriteRequest {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId required");
        }
        if (startTime == null) {
            throw new IllegalArgumentException("startTime required");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId required");
        }
        if (agentType == null || agentType.isBlank()) {
            throw new IllegalArgumentException("agentType required");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status required");
        }
    }

    /** 小时桶起点：截断到整点。 */
    public LocalDateTime bucketStart() {
        return startTime.withMinute(0).withSecond(0).withNano(0);
    }
}
