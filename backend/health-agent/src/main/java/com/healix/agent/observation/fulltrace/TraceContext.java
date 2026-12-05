package com.healix.agent.observation.fulltrace;

import java.util.Objects;

/**
 * 一个 Trace 的不可变身份上下文。
 *
 * <p>不承载业务请求对象、健康原文、Prompt 或思维链。不同 Trace 不得共享可变状态。
 */
public final class TraceContext {

    private final String traceId;
    private final String executionId;
    private final String agentType;

    private TraceContext(String traceId, String executionId, String agentType) {
        this.traceId = requireId(traceId, "traceId");
        this.executionId = blankToNull(executionId);
        this.agentType = blankToNull(agentType);
    }

    public static TraceContext of(String traceId) {
        return new TraceContext(traceId, null, null);
    }

    public static TraceContext of(String traceId, String executionId, String agentType) {
        return new TraceContext(traceId, executionId, agentType);
    }

    public String traceId() {
        return traceId;
    }

    public String executionId() {
        return executionId;
    }

    public String agentType() {
        return agentType;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TraceContext that)) {
            return false;
        }
        return traceId.equals(that.traceId)
                && Objects.equals(executionId, that.executionId)
                && Objects.equals(agentType, that.agentType);
    }

    @Override
    public int hashCode() {
        return Objects.hash(traceId, executionId, agentType);
    }

    @Override
    public String toString() {
        return "TraceContext{traceId=" + traceId + "}";
    }

    private static String requireId(String v, String name) {
        if (v == null || v.isBlank()) {
            throw new IllegalArgumentException(name + " required");
        }
        return v.trim();
    }

    private static String blankToNull(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        return v.trim();
    }
}
