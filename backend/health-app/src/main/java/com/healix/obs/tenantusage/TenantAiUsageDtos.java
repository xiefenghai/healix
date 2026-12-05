package com.healix.obs.tenantusage;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 租户 AI 使用分析专用 DTO。不含 traceId / peopleId / Prompt / 明细。
 * 不得与 Ops 观测 DTO 混用。
 */
public final class TenantAiUsageDtos {

    private TenantAiUsageDtos() {}

    /**
     * 本租户 AI 使用分析汇总（仅 obs_trace_hourly）。
     *
     * @param tenantScopedNote 明确本租户口径与限制说明
     */
    public record SummaryResponse(
            String tenantScopedNote,
            LocalDateTime from,
            LocalDateTime to,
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
            Long tokenPromptKnown,
            Long tokenCompletionKnown,
            Long tokenTotalKnown,
            long tokenIncompleteCount,
            boolean tokenPartiallyMissing,
            List<AgentBucket> byAgentType,
            List<HourlyPoint> hourlyTrend,
            boolean empty) {}

    public record AgentBucket(
            String agentType,
            long requestCount,
            long successCount,
            long failedCount,
            long blockedCount,
            long degradedCount,
            long abortedCount,
            Double successRate) {}

    public record HourlyPoint(
            LocalDateTime bucketStart,
            long requestCount,
            long successCount,
            long failedCount,
            long blockedCount,
            long degradedCount,
            long abortedCount) {}
}
