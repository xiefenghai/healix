package com.healix.obs.detail;

import java.time.LocalDateTime;

public record ObsEventDetail(
        String detailId,
        String traceId,
        LocalDateTime traceStartTime,
        String eventId,
        String spanId,
        String tenantId,
        String agentType,
        String eventCategory,
        String eventType,
        String eventCode,
        String eventSummary,
        LocalDateTime eventTime,
        String severity
) implements ObsDetailPayload {

    public ObsEventDetail {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (traceStartTime == null) {
            throw new IllegalArgumentException("traceStartTime required");
        }
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("eventId required");
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId required");
        }
        if (agentType == null || agentType.isBlank()) {
            throw new IllegalArgumentException("agentType required");
        }
        if (eventCategory == null || eventCategory.isBlank()) {
            throw new IllegalArgumentException("eventCategory required");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType required");
        }
        if (eventCode == null || eventCode.isBlank()) {
            throw new IllegalArgumentException("eventCode required");
        }
        if (eventTime == null) {
            throw new IllegalArgumentException("eventTime required");
        }
        if (severity == null || severity.isBlank()) {
            throw new IllegalArgumentException("severity required");
        }
    }

    @Override
    public ObsDetailKind kind() {
        return ObsDetailKind.EVENT;
    }
}
