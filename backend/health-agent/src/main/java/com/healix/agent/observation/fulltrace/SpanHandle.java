package com.healix.agent.observation.fulltrace;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 单个观测 Span 的生命周期句柄。
 *
 * <p>与业务 {@code AgentExecutionContext.ToolCallSpan} 无关。不写库、不执行业务。
 * 关闭幂等：重复 {@link #closeNormal()} / {@link #closeFailed(String)} 不产生第二次状态跃迁。
 */
public final class SpanHandle {

    public enum CloseOutcome {
        /** 首次成功关闭。 */
        CLOSED_NOW,
        /** 已关闭，本次为幂等忽略。 */
        ALREADY_CLOSED,
        /** 目标状态与已有终态冲突（例如 CLOSED 后再 fail）。 */
        CONFLICT
    }

    private final String traceId;
    private final String spanId;
    private final String parentSpanId;
    private final String spanType;
    private final String spanName;
    private final long startedAtMs;
    private final AtomicReference<SpanState> state = new AtomicReference<>(SpanState.OPEN);
    private volatile Long endedAtMs;
    private volatile String errorCode;

    private SpanHandle(
            String traceId,
            String spanId,
            String parentSpanId,
            String spanType,
            String spanName,
            long startedAtMs) {
        this.traceId = Objects.requireNonNull(traceId, "traceId");
        this.spanId = Objects.requireNonNull(spanId, "spanId");
        this.parentSpanId = parentSpanId;
        this.spanType = Objects.requireNonNull(spanType, "spanType");
        this.spanName = Objects.requireNonNull(spanName, "spanName");
        this.startedAtMs = startedAtMs;
    }

    static SpanHandle open(
            String traceId, String parentSpanId, String spanType, String spanName, long nowMs) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        if (spanType == null || spanType.isBlank()) {
            throw new IllegalArgumentException("spanType required");
        }
        if (spanName == null || spanName.isBlank()) {
            throw new IllegalArgumentException("spanName required");
        }
        String id = UUID.randomUUID().toString().replace("-", "");
        String parent = parentSpanId == null || parentSpanId.isBlank() ? null : parentSpanId.trim();
        return new SpanHandle(traceId.trim(), id, parent, spanType.trim(), spanName.trim(), nowMs);
    }

    public String traceId() {
        return traceId;
    }

    public String spanId() {
        return spanId;
    }

    public String parentSpanId() {
        return parentSpanId;
    }

    public String spanType() {
        return spanType;
    }

    public String spanName() {
        return spanName;
    }

    public long startedAtMs() {
        return startedAtMs;
    }

    public Long endedAtMs() {
        return endedAtMs;
    }

    public String errorCode() {
        return errorCode;
    }

    public SpanState state() {
        return state.get();
    }

    public boolean isOpen() {
        return state.get() == SpanState.OPEN;
    }

    /** 正常结束；幂等。 */
    public CloseOutcome closeNormal() {
        return finish(SpanState.CLOSED, null);
    }

    /** 异常结束；幂等。已 CLOSED 再 fail → CONFLICT。 */
    public CloseOutcome closeFailed(String errorCode) {
        return finish(SpanState.FAILED, errorCode);
    }

    private CloseOutcome finish(SpanState target, String err) {
        for (;;) {
            SpanState cur = state.get();
            if (cur == SpanState.OPEN) {
                if (state.compareAndSet(SpanState.OPEN, target)) {
                    this.endedAtMs = System.currentTimeMillis();
                    if (err != null && !err.isBlank()) {
                        this.errorCode = err.trim();
                    }
                    return CloseOutcome.CLOSED_NOW;
                }
                continue;
            }
            if (cur == target) {
                return CloseOutcome.ALREADY_CLOSED;
            }
            // OPEN→X 成功后的重复调用：同态 ALREADY；异态 CONFLICT
            if (cur == SpanState.CLOSED && target == SpanState.CLOSED) {
                return CloseOutcome.ALREADY_CLOSED;
            }
            if (cur == SpanState.FAILED && target == SpanState.FAILED) {
                return CloseOutcome.ALREADY_CLOSED;
            }
            return CloseOutcome.CONFLICT;
        }
    }
}
