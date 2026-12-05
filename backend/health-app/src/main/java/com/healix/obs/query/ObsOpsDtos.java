package com.healix.obs.query;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** Ops AI 观测查询 DTO。不含 Prompt、peopleId、accountId、堆栈原文。 */
public final class ObsOpsDtos {

    private ObsOpsDtos() {}

    public record OverviewResponse(
            boolean collectionEnabled,
            String collectionState,
            String note,
            LocalDateTime from,
            LocalDateTime to,
            LocalDateTime latestTraceStart,
            long requestCount,
            long successCount,
            long failedCount,
            long blockedCount,
            long degradedCount,
            long abortedCount,
            Double successRate,
            Double avgDurationMs,
            String approxP95Label,
            Long approxP95Ms,
            long modelCallCount,
            long toolCallCount,
            Long tokenPromptKnown,
            Long tokenCompletionKnown,
            Long tokenTotalKnown,
            long tokenIncompleteCount,
            boolean tokenPartiallyMissing,
            boolean coreDropWarning,
            long processDroppedCore,
            List<AgentTypeBucket> agentTypeDistribution,
            List<HourlyPoint> hourlyTrend) {}

    public record AgentTypeBucket(
            String agentType,
            long requestCount,
            long successCount,
            long failedCount,
            long blockedCount,
            long degradedCount,
            long abortedCount) {}

    public record HourlyPoint(
            LocalDateTime bucketStart,
            long requestCount,
            long successCount,
            long failedCount,
            long abortedCount) {}

    public record TraceListItem(
            String traceId,
            LocalDateTime startTime,
            LocalDateTime endTime,
            String tenantId,
            String orgId,
            String agentType,
            String sessionId,
            String staffId,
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
            int toolCallCount) {}

    public record TraceListResponse(
            boolean collectionEnabled,
            String collectionState,
            LocalDateTime from,
            LocalDateTime to,
            long total,
            int page,
            int pageSize,
            List<TraceListItem> items) {}

    public record TraceDetailResponse(
            boolean collectionEnabled,
            String collectionState,
            TraceListItem header,
            String detailNote,
            boolean detailsLoaded,
            boolean spanTreeAvailable,
            List<SpanItem> spans,
            List<ModelItem> models,
            List<ToolItem> tools,
            List<EventItem> events,
            List<ErrorItem> errors) {}

    public record SpanItem(
            String spanId,
            String parentSpanId,
            String spanType,
            String spanName,
            LocalDateTime startTime,
            LocalDateTime endTime,
            Long durationMs,
            String status,
            String errorCode,
            String errorMessage) {}

    public record ModelItem(
            String modelCallId,
            String modelCode,
            String source,
            Integer promptTokens,
            Integer completionTokens,
            Integer totalTokens,
            Long durationMs,
            String status,
            String errorCode) {}

    public record ToolItem(
            String toolCallId,
            String toolCode,
            String toolName,
            String via,
            String effect,
            Long durationMs,
            String status,
            String errorCode,
            Integer resultChars) {}

    public record EventItem(
            String eventId,
            String eventCategory,
            String eventType,
            String eventCode,
            String eventSummary,
            LocalDateTime eventTime,
            String severity) {}

    public record ErrorItem(
            String errorId,
            String errorType,
            String errorCode,
            String errorMessage,
            LocalDateTime occurredAt) {}

    public record AgentAnalysisResponse(
            boolean collectionEnabled,
            String collectionState,
            String note,
            LocalDateTime from,
            LocalDateTime to,
            List<AgentTypeBucket> byAgentType,
            List<HourlyPoint> hourlyTrend) {}

    public record ToolAnalysisResponse(
            boolean collectionEnabled,
            String collectionState,
            String note,
            String coverageNote,
            LocalDateTime from,
            LocalDateTime to,
            long headerToolCallSum,
            List<ToolAgg> byTool) {}

    public record ToolAgg(
            String toolCode,
            String toolName,
            long callCount,
            long okCount,
            long failedCount,
            long rejectedCount,
            Double avgDurationMs) {}

    public record ModelAnalysisResponse(
            boolean collectionEnabled,
            String collectionState,
            String note,
            String coverageNote,
            LocalDateTime from,
            LocalDateTime to,
            long headerModelCallSum,
            Long tokenPromptKnown,
            Long tokenCompletionKnown,
            Long tokenTotalKnown,
            long tokenIncompleteCount,
            boolean tokenPartiallyMissing,
            List<ModelAgg> byModel) {}

    public record ModelAgg(
            String modelCode,
            String source,
            long callCount,
            long okCount,
            long errorCount,
            Long promptTokensSum,
            Long completionTokensSum,
            Double avgDurationMs) {}

    public record SecurityResponse(
            boolean collectionEnabled,
            String collectionState,
            String coverageNote,
            LocalDateTime from,
            LocalDateTime to,
            List<EventItem> securityEvents,
            List<ErrorItem> technicalErrors) {}

    public record SettingsResponse(
            boolean collectionEnabled,
            String collectionState,
            String degradeReason,
            boolean poolCreated,
            Map<String, Object> writeCounters,
            Map<String, Object> kernelCounters,
            List<MaintenanceJobStatus> maintenanceJobs,
            String note) {}

    public record MaintenanceJobStatus(
            String jobCode,
            String displayName,
            boolean enabled,
            String lastStatus,
            String lastMessage,
            LocalDateTime lastFireAt,
            LocalDateTime nextFireAt) {}
}
