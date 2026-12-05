package com.healix.obs.detail;

import java.time.LocalDateTime;

public record ObsErrorDetail(
        String detailId,
        String traceId,
        LocalDateTime traceStartTime,
        String errorId,
        String spanId,
        String errorType,
        String errorCode,
        String errorMessage,
        String stackSummary,
        LocalDateTime occurredAt
) implements ObsDetailPayload {

    public ObsErrorDetail {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (traceStartTime == null) {
            throw new IllegalArgumentException("traceStartTime required");
        }
        if (errorId == null || errorId.isBlank()) {
            throw new IllegalArgumentException("errorId required");
        }
        if (errorType == null || errorType.isBlank()) {
            throw new IllegalArgumentException("errorType required");
        }
        if (occurredAt == null) {
            throw new IllegalArgumentException("occurredAt required");
        }
    }

    @Override
    public ObsDetailKind kind() {
        return ObsDetailKind.ERROR;
    }
}
