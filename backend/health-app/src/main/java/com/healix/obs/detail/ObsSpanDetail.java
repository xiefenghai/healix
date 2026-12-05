package com.healix.obs.detail;

import java.time.LocalDateTime;
import java.util.Map;

public record ObsSpanDetail(
        String detailId,
        String traceId,
        LocalDateTime traceStartTime,
        String spanId,
        String parentSpanId,
        String tenantId,
        String agentType,
        String spanType,
        String spanName,
        LocalDateTime startTime,
        LocalDateTime endTime,
        Long durationMs,
        String status,
        String inputSummary,
        String outputSummary,
        String errorCode,
        String errorMessage,
        Map<String, String> attributes
) implements ObsDetailPayload {

    public ObsSpanDetail {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (traceStartTime == null) {
            throw new IllegalArgumentException("traceStartTime required");
        }
        if (spanId == null || spanId.isBlank()) {
            throw new IllegalArgumentException("spanId required");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId required");
        }
        if (agentType == null || agentType.isBlank()) {
            throw new IllegalArgumentException("agentType required");
        }
        if (spanType == null || spanType.isBlank()) {
            throw new IllegalArgumentException("spanType required");
        }
        if (spanName == null || spanName.isBlank()) {
            throw new IllegalArgumentException("spanName required");
        }
        if (startTime == null) {
            throw new IllegalArgumentException("startTime required");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status required");
        }
    }

    @Override
    public ObsDetailKind kind() {
        return ObsDetailKind.SPAN;
    }
}
