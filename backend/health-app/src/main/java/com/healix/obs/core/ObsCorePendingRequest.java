package com.healix.obs.core;

import com.healix.obs.attribution.TenantAttributionRules;

import java.time.LocalDateTime;

/**
 * 请求侧入队载荷：不含最终归属 tenantId。
 * Patient 只带 peopleId；Care Copilot 只带 sessionTenantId（及可选 orgId）。
 * 归属在异步写入线程判定后再构造 {@link ObsCoreWriteRequest}。
 */
public record ObsCorePendingRequest(
        String traceId,
        String executionId,
        LocalDateTime startTime,
        LocalDateTime endTime,
        String agentType,
        /** Care Copilot 会话租户；Patient 必须为 null（禁止用其他字段冒充）。 */
        String sessionTenantId,
        /** Care Copilot 机构；Patient 写入时强制为空。 */
        String orgId,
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
    public ObsCorePendingRequest {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("executionId required");
        }
        if (startTime == null) {
            throw new IllegalArgumentException("startTime required");
        }
        if (agentType == null || agentType.isBlank()) {
            throw new IllegalArgumentException("agentType required");
        }
        if (status == null || status.isBlank()) {
            throw new IllegalArgumentException("status required");
        }
        if (TenantAttributionRules.AGENT_PATIENT.equals(agentType) && sessionTenantId != null) {
            throw new IllegalArgumentException("Patient pending must not carry sessionTenantId");
        }
    }

    /** 用已判定的归属构造写入请求；Header 与 Hourly 共用同一 tenantId。 */
    public ObsCoreWriteRequest toWriteRequest(String attributedTenantId) {
        if (attributedTenantId == null || attributedTenantId.isBlank()) {
            throw new IllegalArgumentException("attributedTenantId required");
        }
        String headerOrgId = TenantAttributionRules.AGENT_CARE_COPILOT.equals(agentType) ? orgId : null;
        return new ObsCoreWriteRequest(
                traceId,
                executionId,
                startTime,
                endTime,
                attributedTenantId,
                headerOrgId,
                agentType,
                sessionId,
                accountId,
                peopleId,
                staffId,
                requestSummary,
                durationMs,
                status,
                abortReason,
                errorCode,
                errorMessage,
                detailSampled,
                tokenPrompt,
                tokenCompletion,
                tokenTotal,
                tokenComplete,
                modelCallCount,
                toolCallCount,
                infraTraceId);
    }
}
