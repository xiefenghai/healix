package com.healix.obs.detail;

import java.time.LocalDateTime;

public record ObsToolDetail(
        String detailId,
        String traceId,
        LocalDateTime traceStartTime,
        String toolCallId,
        String spanId,
        String toolCode,
        String toolName,
        String agentType,
        String toolCategory,
        String effect,
        String via,
        Long durationMs,
        String status,
        String errorCode,
        Integer retryCount,
        Integer resultChars
) implements ObsDetailPayload {

    public ObsToolDetail {
        if (detailId == null || detailId.isBlank()) {
            throw new IllegalArgumentException("detailId required");
        }
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (traceStartTime == null) {
            throw new IllegalArgumentException("traceStartTime required");
        }
        if (toolCallId == null || toolCallId.isBlank()) {
            throw new IllegalArgumentException("toolCallId required");
        }
        if (toolCode == null || toolCode.isBlank()) {
            throw new IllegalArgumentException("toolCode required");
        }
        if (agentType == null || agentType.isBlank()) {
            throw new IllegalArgumentException("agentType required");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status required");
        }
    }

    @Override
    public ObsDetailKind kind() {
        return ObsDetailKind.TOOL;
    }
}
