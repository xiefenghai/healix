package com.healix.obs.stageio;

import java.time.LocalDateTime;

/** 持久化行：obs_agent_stage_io。 */
public record ObsStageIoRow(
        LocalDateTime traceStartTime,
        String traceId,
        String spanId,
        String parentSpanId,
        String tenantId,
        String agentType,
        String stage,
        String status,
        String reasonCode,
        LocalDateTime startedAt,
        LocalDateTime finishedAt,
        Long durationMs,
        String payloadType,
        String payloadVersion,
        String sensitivityLevel,
        String redactionStatus,
        String captureStatus,
        String inputSummary,
        String outputSummary,
        String inputPayload,
        String outputPayload,
        String attributesJson) {}
