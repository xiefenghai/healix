package com.healix.agent.observation.stageio;

import java.util.Map;

/**
 * 单节点真实 I/O 记录。payload 为已按等级处理的结构化 Map（可序列化为 JSON）；
 * 不得在 OFF 时伪造完整 I/O。
 */
public record AgentStageIoRecord(
        String traceId,
        String spanId,
        String parentSpanId,
        AgentStage stage,
        Object inputPayload,
        Object outputPayload,
        StageIoStatus status,
        String reasonCode,
        long startedAtMs,
        long finishedAtMs,
        String payloadType,
        String payloadVersion,
        String sensitivityLevel,
        String redactionStatus,
        String captureStatus,
        Map<String, String> attributes) {

    public AgentStageIoRecord {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (stage == null) {
            throw new IllegalArgumentException("stage required");
        }
        status = status == null ? StageIoStatus.OK : status;
        payloadType = payloadType == null || payloadType.isBlank() ? "stage-io/json" : payloadType;
        payloadVersion = payloadVersion == null || payloadVersion.isBlank() ? "v1" : payloadVersion;
        sensitivityLevel = sensitivityLevel == null || sensitivityLevel.isBlank() ? "INTERNAL" : sensitivityLevel;
        redactionStatus = redactionStatus == null || redactionStatus.isBlank() ? "UNKNOWN" : redactionStatus;
        captureStatus = captureStatus == null || captureStatus.isBlank() ? "CAPTURED" : captureStatus;
        attributes = attributes == null ? Map.of() : Map.copyOf(attributes);
    }

    public long durationMs() {
        if (finishedAtMs <= 0 || startedAtMs <= 0) {
            return Math.max(0L, finishedAtMs - startedAtMs);
        }
        return Math.max(0L, finishedAtMs - startedAtMs);
    }
}
