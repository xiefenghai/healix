package com.healix.agent.observation.stageio;

import com.healix.agent.harness.AgentExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Patient Agent 节点 I/O 采集门面。采集失败永不抛出，不得影响业务。
 *
 * <p>不创建第二套 Trace 生命周期：仅绑定 {@link AgentExecutionContext#traceId()}。
 */
public final class AgentStageIo {

    private static final Logger log = LoggerFactory.getLogger(AgentStageIo.class);
    private static final AtomicReference<AgentStageIoSink> SINK = new AtomicReference<>();
    private static final AtomicReference<Supplier<IoCaptureLevel>> LEVEL_SUPPLIER =
            new AtomicReference<>(() -> IoCaptureLevel.OFF);

    private AgentStageIo() {}

    public static void setSink(AgentStageIoSink sink) {
        SINK.set(sink);
        log.debug("stage-io sink {} identity={}", sink == null ? "cleared" : "set", System.identityHashCode(AgentStageIo.class));
    }

    public static void setLevelSupplier(Supplier<IoCaptureLevel> supplier) {
        LEVEL_SUPPLIER.set(supplier == null ? () -> IoCaptureLevel.OFF : supplier);
    }

    public static IoCaptureLevel currentLevel() {
        try {
            Supplier<IoCaptureLevel> s = LEVEL_SUPPLIER.get();
            IoCaptureLevel level = s == null ? null : s.get();
            return level == null ? IoCaptureLevel.OFF : level;
        } catch (Throwable t) {
            return IoCaptureLevel.OFF;
        }
    }

    /** 当前 Trace 钉扎等级；无上下文时回退到供应商快照。 */
    public static IoCaptureLevel pinnedLevel() {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            IoCaptureLevel pinned = StageIoTracePin.get(ctx.traceId());
            if (pinned != null) {
                return pinned;
            }
        }
        return currentLevel();
    }

    /** REQUEST 入口钉扎；仅首次生效。 */
    public static void pinLevelForCurrentTrace() {
        try {
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx == null || ctx.traceId() == null || ctx.traceId().isBlank()) {
                log.warn("stage-io pin skipped: no context");
                return;
            }
            IoCaptureLevel level = currentLevel();
            StageIoTracePin.pinIfAbsent(ctx.traceId(), level);
        } catch (Throwable ignored) {
            // 采集旁路
        }
    }

    public static void clearPin(String traceId) {
        StageIoTracePin.clear(traceId);
    }

    public static String newSpanId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    public static void record(
            AgentStage stage,
            Object inputPayload,
            Object outputPayload,
            StageIoStatus status,
            String reasonCode,
            long startedAtMs,
            String parentSpanId,
            Map<String, String> attributes) {
        record(
                stage,
                inputPayload,
                outputPayload,
                status,
                reasonCode,
                startedAtMs,
                System.currentTimeMillis(),
                parentSpanId,
                attributes);
    }

    public static void record(
            AgentStage stage,
            Object inputPayload,
            Object outputPayload,
            StageIoStatus status,
            String reasonCode,
            long startedAtMs,
            long finishedAtMs,
            String parentSpanId,
            Map<String, String> attributes) {
        try {
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx == null || ctx.traceId() == null || ctx.traceId().isBlank()) {
                return;
            }
            IoCaptureLevel level = pinnedLevel();
            if (!level.capturesMetadata()) {
                return;
            }
            String captureStatus = "CAPTURED";
            String redaction = "NONE";
            Object in = inputPayload;
            Object out = outputPayload;
            if (!level.capturesPayloadBody()) {
                in = Map.of("captureStatus", "NOT_CAPTURED", "level", level.name());
                out = Map.of("captureStatus", "NOT_CAPTURED", "level", level.name());
                captureStatus = "NOT_CAPTURED";
                redaction = "STRIPPED";
            } else if (level == IoCaptureLevel.REDACTED_DETAIL) {
                redaction = "REDACTED";
            } else if (level == IoCaptureLevel.FULL_DETAIL) {
                redaction = "FULL_INTERNAL";
            }
            Map<String, String> attrs = new LinkedHashMap<>();
            if (attributes != null) {
                attrs.putAll(attributes);
            }
            // 异步落库线程无 ThreadLocal，必须在此固化身份
            if (ctx.tenantId() != null && !ctx.tenantId().isBlank()) {
                attrs.putIfAbsent("tenantId", ctx.tenantId());
            }
            if (ctx.agentType() != null && !ctx.agentType().isBlank()) {
                attrs.putIfAbsent("agentType", ctx.agentType());
            }
            if (ctx.startedAtMs() > 0) {
                attrs.putIfAbsent("traceStartMs", Long.toString(ctx.startedAtMs()));
            }
            if (ctx.peopleId() != null && !ctx.peopleId().isBlank()) {
                attrs.putIfAbsent("peopleId", ctx.peopleId());
            }
            AgentStageIoRecord record = new AgentStageIoRecord(
                    ctx.traceId(),
                    newSpanId(),
                    parentSpanId,
                    stage,
                    in,
                    out,
                    status == null ? StageIoStatus.OK : status,
                    reasonCode,
                    startedAtMs > 0 ? startedAtMs : finishedAtMs,
                    finishedAtMs,
                    "stage-io/json",
                    "v1",
                    "INTERNAL",
                    redaction,
                    captureStatus,
                    attrs);
            AgentStageIoSink sink = SINK.get();
            if (sink != null) {
                sink.accept(record);
            }
        } catch (Throwable ignored) {
            // 采集失败不得影响业务
        }
    }

    public static void recordCaptureFailed(AgentStage stage, String reasonCode, long startedAtMs) {
        try {
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx == null) {
                return;
            }
            if (!pinnedLevel().capturesMetadata()) {
                return;
            }
            Map<String, Object> marker = new LinkedHashMap<>();
            marker.put("captureStatus", "CAPTURE_FAILED");
            marker.put("reason", reasonCode == null ? "UNKNOWN" : reasonCode);
            AgentStageIoRecord record = new AgentStageIoRecord(
                    ctx.traceId(),
                    newSpanId(),
                    null,
                    stage,
                    marker,
                    marker,
                    StageIoStatus.CAPTURE_FAILED,
                    reasonCode,
                    startedAtMs,
                    System.currentTimeMillis(),
                    "stage-io/json",
                    "v1",
                    "INTERNAL",
                    "UNKNOWN",
                    "CAPTURE_FAILED",
                    Map.of());
            AgentStageIoSink sink = SINK.get();
            if (sink != null) {
                sink.accept(record);
            }
        } catch (Throwable ignored) {
            // ignore
        }
    }
}
