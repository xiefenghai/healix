package com.healix.agent.observation.fulltrace;

/**
 * 显式上下文快照：可跨线程 restore。
 *
 * <p>不可变。并行子任务应各自 restore 同一快照并创建独立 {@link SpanHandle}；
 * 不得修改共享 Snapshot，也不得在 Snapshot 缺失时伪造父子关系。
 */
public final class TraceSnapshot {

    private final String traceId;
    /** 捕获时的当前 Span；子 Span 的 parentSpanId 应等于此值（根捕获时可为 null）。 */
    private final String parentSpanId;
    private final String currentSpanId;

    private TraceSnapshot(String traceId, String parentSpanId, String currentSpanId) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        this.traceId = traceId.trim();
        this.parentSpanId = blankToNull(parentSpanId);
        this.currentSpanId = blankToNull(currentSpanId);
    }

    public static TraceSnapshot of(String traceId, String parentSpanId, String currentSpanId) {
        return new TraceSnapshot(traceId, parentSpanId, currentSpanId);
    }

    public String traceId() {
        return traceId;
    }

    public String parentSpanId() {
        return parentSpanId;
    }

    public String currentSpanId() {
        return currentSpanId;
    }

    public boolean hasParentSpan() {
        return parentSpanId != null;
    }

    @Override
    public String toString() {
        return "TraceSnapshot{traceId=" + traceId + ", parentSpanId=" + parentSpanId + "}";
    }

    private static String blankToNull(String v) {
        if (v == null || v.isBlank()) {
            return null;
        }
        return v.trim();
    }
}
