package com.healix.obs.sidecar;

import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLogObserver;
import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.agent.observation.ObservationClock;
import com.healix.agent.observation.QueueOfferResult;
import com.healix.agent.observation.TerminalStatus;
import com.healix.agent.observation.TerminalStatusCalculator;
import com.healix.agent.observation.TerminalStatusFlags;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.attribution.TenantAttributionRules;
import com.healix.obs.collection.CollectionPolicy;
import com.healix.obs.collection.CollectionProfile;
import com.healix.obs.core.ObsCorePendingRequest;
import com.healix.obs.fulltrace.FullTraceBridge;
import com.healix.obs.detail.ObsErrorDetail;
import com.healix.obs.detail.ObsModelDetail;
import com.healix.obs.detail.ObsRedactor;
import com.healix.obs.detail.ObsToolDetail;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Harness 旁路观测适配器：消费 {@link AgentExecutionLogObserver} 白名单事件，
 * 非阻塞入队到 {@link ObservationPipeline}。失败一律吞掉。
 *
 * <p>不查 Membership、不访问观测库；身份字段仅在 REQUEST_RECEIVED 时从
 * {@link AgentExecutionContext#current()} 捕获（与 open 同线程）。
 *
 * <p>流式模型回调若丢失 ThreadLocal，既有 Listener 不记账，本 Sidecar 也不伪造明细。
 */
public final class ObservationSidecar implements AgentExecutionLogObserver {

    private static final Logger log = LoggerFactory.getLogger(ObservationSidecar.class);
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final TerminalStatusCalculator STATUS = new TerminalStatusCalculator();

    private final ObservationPipeline pipeline;
    private final CollectionPolicy collectionPolicy;
    private final ObservationClock clock;
    private final FullTraceBridge fullTraceBridge;
    private final ConcurrentMap<String, TraceBuffer> buffers = new ConcurrentHashMap<>();
    private final AtomicLong eventsSeen = new AtomicLong();
    private final AtomicLong eventsIgnored = new AtomicLong();
    private final AtomicInteger offerFailures = new AtomicInteger();

    public ObservationSidecar(
            ObservationPipeline pipeline,
            CollectionPolicy collectionPolicy,
            ObservationClock clock) {
        this(pipeline, collectionPolicy, clock, null);
    }

    public ObservationSidecar(
            ObservationPipeline pipeline,
            CollectionPolicy collectionPolicy,
            ObservationClock clock,
            FullTraceBridge fullTraceBridge) {
        this.pipeline = Objects.requireNonNull(pipeline, "pipeline");
        this.collectionPolicy = Objects.requireNonNull(collectionPolicy, "collectionPolicy");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.fullTraceBridge = fullTraceBridge;
    }

    public ObservationPipeline pipeline() {
        return pipeline;
    }

    public CollectionPolicy collectionPolicy() {
        return collectionPolicy;
    }

    public Optional<FullTraceBridge> fullTraceBridge() {
        return Optional.ofNullable(fullTraceBridge);
    }

    /** 测试/诊断：查询在途 Trace 钉扎的 CollectionProfile。 */
    public Optional<CollectionProfile> pinnedCollectionProfile(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return Optional.empty();
        }
        TraceBuffer buf = buffers.get(traceId);
        return buf == null ? Optional.empty() : Optional.of(buf.collectionProfile);
    }

    public long eventsSeen() {
        return eventsSeen.get();
    }

    public long eventsIgnored() {
        return eventsIgnored.get();
    }

    public int offerFailures() {
        return offerFailures.get();
    }

    public int openTraceBuffers() {
        return buffers.size();
    }

    /** 测试用：清空缓冲。 */
    public void clearBuffers() {
        buffers.clear();
    }

    @Override
    public void onEvent(String level, String event, Map<String, ?> fields) {
        eventsSeen.incrementAndGet();
        if (event == null || fields == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        try {
            switch (event) {
                case "REQUEST_RECEIVED" -> onRequestReceived(fields);
                case "MODEL_REQUEST" -> onModelRequest(fields);
                case "MODEL_RESPONSE" -> onModelResponse(fields);
                case "MODEL_ERROR" -> onModelError(fields);
                case "TOOL_CALL_COMPLETED", "TOOL_CALL_FAILED" -> onToolFinished(fields);
                case "TOOL_CALL_REJECTED" -> onToolRejected(fields);
                case "EXECUTION_COMPLETED", "EXECUTION_FAILED" -> onExecutionFinished(event, fields);
                default -> eventsIgnored.incrementAndGet();
            }
        } catch (Throwable t) {
            offerFailures.incrementAndGet();
            log.debug("obs sidecar event handling failed event={}", event, t);
        }
    }

    private void onRequestReceived(Map<String, ?> fields) {
        String traceId = str(fields, "traceId");
        if (traceId == null) {
            return;
        }
        AgentExecutionContext ctx = AgentExecutionContext.current();
        CollectionProfile pinned = collectionPolicy.snapshotProfile();
        TraceBuffer buf = new TraceBuffer(traceId, pinned);
        buf.executionId = str(fields, "executionId");
        buf.agentType = str(fields, "agentType");
        buf.sessionId = str(fields, "sessionId");
        Long ts = longVal(fields, "ts");
        buf.startedAtMs = ts != null ? ts : clock.epochMilli();
        if (ctx != null && Objects.equals(ctx.traceId(), traceId)) {
            buf.executionId = firstNonBlank(buf.executionId, ctx.executionId());
            buf.agentType = firstNonBlank(buf.agentType, ctx.agentType());
            buf.sessionId = firstNonBlank(buf.sessionId, ctx.sessionId());
            buf.accountId = ctx.accountId();
            buf.staffId = ctx.staffId();
            buf.startedAtMs = ctx.startedAtMs() > 0 ? ctx.startedAtMs() : buf.startedAtMs;
            if (TenantAttributionRules.AGENT_CARE_COPILOT.equals(ctx.agentType())) {
                buf.sessionTenantId = blankToNull(ctx.tenantId());
                buf.orgId = blankToNull(ctx.orgId());
                buf.peopleId = null;
            } else if (TenantAttributionRules.AGENT_PATIENT.equals(ctx.agentType())) {
                buf.peopleId = blankToNull(ctx.peopleId());
                buf.sessionTenantId = null;
                buf.orgId = null;
            } else {
                buf.peopleId = blankToNull(ctx.peopleId());
                buf.sessionTenantId = blankToNull(ctx.tenantId());
                buf.orgId = blankToNull(ctx.orgId());
            }
        }
        buffers.put(traceId, buf);
        if (fullTraceBridge != null) {
            try {
                fullTraceBridge.onTraceOpened(traceId, pinned, buf.startedAtMs);
            } catch (Throwable t) {
                log.debug("fulltrace open hook failed", t);
            }
        }
    }

    private void onModelRequest(Map<String, ?> fields) {
        TraceBuffer buf = bufferOf(fields);
        if (buf == null) {
            // 流式/异步回调无上下文时 Listener 本就不记账；此处不伪造
            eventsIgnored.incrementAndGet();
            return;
        }
        String source = str(fields, "source");
        String modelCallId = UUID.randomUUID().toString().replace("-", "");
        buf.openModelCalls.addLast(new OpenModelCall(modelCallId, source, str(fields, "model"), clock.epochMilli()));
        buf.modelCallCount++;
    }

    private void onModelResponse(Map<String, ?> fields) {
        TraceBuffer buf = bufferOf(fields);
        if (buf == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        OpenModelCall open = takeOpenModel(buf, str(fields, "source"));
        String modelCallId = open != null ? open.modelCallId : UUID.randomUUID().toString().replace("-", "");
        Integer tokenIn = intVal(fields, "tokenIn");
        Integer tokenOut = intVal(fields, "tokenOut");
        // Token 合成规则未决：只透传两侧已知值，不填 total、不宣称 complete
        if (tokenIn != null) {
            buf.tokenPrompt = sumNullable(buf.tokenPrompt, tokenIn);
        }
        if (tokenOut != null) {
            buf.tokenCompletion = sumNullable(buf.tokenCompletion, tokenOut);
        }
        Long duration = longVal(fields, "latencyMs");
        ObsModelDetail detail = new ObsModelDetail(
                newDetailId(),
                buf.traceId,
                toLocal(buf.startedAtMs),
                modelCallId,
                null,
                null,
                firstNonBlank(str(fields, "model"), open == null ? null : open.model),
                firstNonBlank(str(fields, "source"), open == null ? null : open.source),
                tokenIn,
                tokenOut,
                null,
                duration,
                "OK",
                null,
                null);
        offerSuccess(detail, buf);
    }

    private void onModelError(Map<String, ?> fields) {
        TraceBuffer buf = bufferOf(fields);
        if (buf == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        OpenModelCall open = takeOpenModel(buf, str(fields, "source"));
        String modelCallId = open != null ? open.modelCallId : UUID.randomUUID().toString().replace("-", "");
        ObsModelDetail detail = new ObsModelDetail(
                newDetailId(),
                buf.traceId,
                toLocal(buf.startedAtMs),
                modelCallId,
                null,
                null,
                firstNonBlank(str(fields, "model"), open == null ? null : open.model),
                firstNonBlank(str(fields, "source"), open == null ? null : open.source),
                null,
                null,
                null,
                longVal(fields, "latencyMs"),
                "ERROR",
                ObsRedactor.sanitizeMessage(str(fields, "exceptionClass")),
                null);
        offerKeep(detail);
    }

    private void onToolFinished(Map<String, ?> fields) {
        TraceBuffer buf = bufferOf(fields);
        if (buf == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        String toolCode = str(fields, "toolCode");
        if (toolCode == null) {
            return;
        }
        String status = str(fields, "status");
        String toolCallId = firstNonBlank(str(fields, "toolCallId"), UUID.randomUUID().toString().replace("-", ""));
        ObsToolDetail detail = new ObsToolDetail(
                newDetailId(),
                buf.traceId,
                toLocal(buf.startedAtMs),
                toolCallId,
                null,
                toolCode,
                toolCode,
                firstNonBlank(buf.agentType, str(fields, "agentType"), "UNKNOWN"),
                null,
                str(fields, "effect"),
                str(fields, "via"),
                longVal(fields, "durationMs") != null ? longVal(fields, "durationMs") : longVal(fields, "latencyMs"),
                firstNonBlank(status, "UNKNOWN"),
                ObsRedactor.sanitizeMessage(firstNonBlank(str(fields, "errorCode"), str(fields, "exceptionClass"))),
                null,
                intVal(fields, "resultChars"));
        if ("OK".equals(status)) {
            buf.toolCallCount++;
            offerSuccess(detail, buf);
        } else {
            buf.toolCallCount++;
            offerKeep(detail);
        }
    }

    private void onToolRejected(Map<String, ?> fields) {
        TraceBuffer buf = bufferOf(fields);
        if (buf == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        String toolCode = firstNonBlank(str(fields, "toolCode"), "unknown");
        String toolCallId = firstNonBlank(str(fields, "toolCallId"), UUID.randomUUID().toString().replace("-", ""));
        ObsToolDetail detail = new ObsToolDetail(
                newDetailId(),
                buf.traceId,
                toLocal(buf.startedAtMs),
                toolCallId,
                null,
                toolCode,
                toolCode,
                firstNonBlank(buf.agentType, str(fields, "agentType"), "UNKNOWN"),
                null,
                null,
                str(fields, "via"),
                null,
                "REJECTED",
                ObsRedactor.sanitizeMessage(firstNonBlank(str(fields, "rejectionReason"), str(fields, "reason"))),
                null,
                null);
        offerKeep(detail);
    }

    private void onExecutionFinished(String event, Map<String, ?> fields) {
        String traceId = str(fields, "traceId");
        if (traceId == null) {
            return;
        }
        TraceBuffer buf = buffers.remove(traceId);
        if (buf == null) {
            // close 幂等第二次：无缓冲则忽略，避免重复提交终态
            eventsIgnored.incrementAndGet();
            return;
        }
        if (!buf.coreOffered.compareAndSet(false, true)) {
            eventsIgnored.incrementAndGet();
            return;
        }
        // close() 在打日志时 CURRENT 仍绑定，可补全身份
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null && Objects.equals(ctx.traceId(), traceId)) {
            enrichFromContext(buf, ctx);
        }
        String harnessStatus = str(fields, "status");
        String reason = str(fields, "reason");
        TerminalStatus terminal = mapTerminal(harnessStatus, reason);
        long endMs = clock.epochMilli();
        Long latency = longVal(fields, "latencyMs");
        if (latency != null && buf.startedAtMs > 0) {
            endMs = buf.startedAtMs + Math.max(0L, latency);
        }
        Integer modelCount = intVal(fields, "totalModelRequests");
        Integer toolCount = intVal(fields, "toolCalls");
        if (modelCount != null) {
            buf.modelCallCount = Math.max(buf.modelCallCount, modelCount);
        }
        if (toolCount != null) {
            buf.toolCallCount = Math.max(buf.toolCallCount, toolCount);
        }
        String agentType = firstNonBlank(buf.agentType, str(fields, "agentType"));
        if (agentType == null) {
            eventsIgnored.incrementAndGet();
            return;
        }
        String sessionTenantId = TenantAttributionRules.AGENT_CARE_COPILOT.equals(agentType)
                ? buf.sessionTenantId
                : null;
        String orgId = TenantAttributionRules.AGENT_CARE_COPILOT.equals(agentType) ? buf.orgId : null;
        String peopleId = TenantAttributionRules.AGENT_PATIENT.equals(agentType) ? buf.peopleId : null;
        ObsCorePendingRequest pending = new ObsCorePendingRequest(
                buf.traceId,
                firstNonBlank(buf.executionId, str(fields, "executionId"), UUID.randomUUID().toString()),
                toLocal(buf.startedAtMs),
                toLocal(endMs),
                agentType,
                sessionTenantId,
                orgId,
                firstNonBlank(buf.sessionId, str(fields, "sessionId")),
                buf.accountId,
                peopleId,
                buf.staffId,
                null,
                latency != null ? latency : Math.max(0L, endMs - buf.startedAtMs),
                terminal.name(),
                reason,
                "EXECUTION_FAILED".equals(event) ? "EXECUTION_FAILED" : null,
                ObsRedactor.sanitizeMessage(str(fields, "detail")),
                buf.detailSampled,
                buf.tokenPrompt,
                buf.tokenCompletion,
                null,
                false,
                buf.modelCallCount,
                buf.toolCallCount,
                null);
        safeOffer(() -> pipeline.offerCore(pending));
        if ("EXECUTION_FAILED".equals(event)) {
            ObsErrorDetail error = new ObsErrorDetail(
                    newDetailId(),
                    buf.traceId,
                    toLocal(buf.startedAtMs),
                    UUID.randomUUID().toString().replace("-", ""),
                    null,
                    "TECHNICAL",
                    "EXECUTION_FAILED",
                    ObsRedactor.sanitizeMessage(firstNonBlank(str(fields, "detail"), reason)),
                    null,
                    toLocal(endMs));
            offerKeep(error);
        }
        if (fullTraceBridge != null) {
            try {
                fullTraceBridge.onTraceClosed(buf.traceId, firstNonBlank(reason, event));
            } catch (Throwable t) {
                log.debug("fulltrace close hook failed", t);
            }
        }
    }

    private static void enrichFromContext(TraceBuffer buf, AgentExecutionContext ctx) {
        buf.executionId = firstNonBlank(buf.executionId, ctx.executionId());
        buf.agentType = firstNonBlank(buf.agentType, ctx.agentType());
        buf.sessionId = firstNonBlank(buf.sessionId, ctx.sessionId());
        buf.accountId = firstNonBlank(buf.accountId, ctx.accountId());
        buf.staffId = firstNonBlank(buf.staffId, ctx.staffId());
        if (TenantAttributionRules.AGENT_CARE_COPILOT.equals(ctx.agentType())) {
            if (buf.sessionTenantId == null) {
                buf.sessionTenantId = blankToNull(ctx.tenantId());
            }
            if (buf.orgId == null) {
                buf.orgId = blankToNull(ctx.orgId());
            }
            buf.peopleId = null;
        } else if (TenantAttributionRules.AGENT_PATIENT.equals(ctx.agentType())) {
            if (buf.peopleId == null) {
                buf.peopleId = blankToNull(ctx.peopleId());
            }
            buf.sessionTenantId = null;
            buf.orgId = null;
        }
    }

    private static TerminalStatus mapTerminal(String harnessStatus, String reason) {
        boolean failed = "FAILED".equals(harnessStatus)
                || AgentAbortReason.FAILED.name().equals(reason)
                || AgentAbortReason.CONTEXT_MISSING.name().equals(reason)
                || AgentAbortReason.CONTEXT_MISMATCH.name().equals(reason);
        boolean clientGone = AgentAbortReason.CLIENT_GONE.name().equals(reason);
        boolean sseTimeout = AgentAbortReason.SSE_TIMEOUT.name().equals(reason);
        boolean deadline = AgentAbortReason.DEADLINE.name().equals(reason);
        boolean replyCommitted = !failed && !clientGone && !sseTimeout && !deadline;
        return STATUS.decide(TerminalStatusFlags.builder()
                .replyCommitted(replyCommitted)
                .abortClientGone(clientGone)
                .abortSseTimeout(sseTimeout)
                .abortDeadline(deadline)
                .finalTechnicalFailure(failed)
                .build());
    }

    private void offerSuccess(com.healix.obs.detail.ObsDetailPayload detail, TraceBuffer buf) {
        // 使用 Trace 创建时钉扎的 Profile，不受后续 D13 开关切换影响
        DetailSampleStrategy pinned = CollectionPolicy.strategyFor(buf.collectionProfile);
        if (pinned.sampleSuccessDetail(detail.traceId())) {
            buf.detailSampled = true;
        }
        QueueOfferResult result = safeOffer(() -> pipeline.offerSuccessDetail(detail, pinned));
        notifyOffer(buf, detail.detailId(), result, true);
    }

    private void offerKeep(com.healix.obs.detail.ObsDetailPayload detail) {
        TraceBuffer buf = buffers.get(detail.traceId());
        QueueOfferResult result = safeOffer(() -> pipeline.offerKeepDetail(detail));
        if (buf != null) {
            notifyOffer(buf, detail.detailId(), result, false);
        } else if (fullTraceBridge != null && result != null) {
            fullTraceBridge.onDetailOffer(detail.traceId(), detail.detailId(), null, result, false);
        }
    }

    private void notifyOffer(
            TraceBuffer buf, String detailId, QueueOfferResult result, boolean successDetailPath) {
        if (fullTraceBridge == null || result == null) {
            return;
        }
        try {
            fullTraceBridge.onDetailOffer(
                    buf.traceId, detailId, buf.collectionProfile, result, successDetailPath);
        } catch (Throwable t) {
            log.debug("fulltrace offer notify failed", t);
        }
    }

    private QueueOfferResult safeOffer(OfferCall call) {
        try {
            return call.run();
        } catch (Throwable t) {
            offerFailures.incrementAndGet();
            log.debug("obs sidecar offer failed", t);
            return null;
        }
    }

    private TraceBuffer bufferOf(Map<String, ?> fields) {
        String traceId = str(fields, "traceId");
        if (traceId == null) {
            return null;
        }
        TraceBuffer existing = buffers.get(traceId);
        if (existing != null) {
            return existing;
        }
        // 细节事件偶发早于 REQUEST 缓冲可见时，尝试从 current 补建
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null && Objects.equals(ctx.traceId(), traceId)) {
            CollectionProfile pinned = collectionPolicy.snapshotProfile();
            TraceBuffer buf = new TraceBuffer(traceId, pinned);
            enrichFromContext(buf, ctx);
            buf.startedAtMs = ctx.startedAtMs() > 0 ? ctx.startedAtMs() : clock.epochMilli();
            TraceBuffer raced = buffers.putIfAbsent(traceId, buf);
            if (raced == null && fullTraceBridge != null) {
                try {
                    fullTraceBridge.onTraceOpened(traceId, pinned, buf.startedAtMs);
                } catch (Throwable t) {
                    log.debug("fulltrace open hook failed", t);
                }
            }
            return raced != null ? raced : buf;
        }
        return null;
    }

    private static OpenModelCall takeOpenModel(TraceBuffer buf, String source) {
        if (buf.openModelCalls.isEmpty()) {
            return null;
        }
        if (source != null) {
            for (int i = 0; i < buf.openModelCalls.size(); i++) {
                OpenModelCall c = buf.openModelCalls.pollFirst();
                if (c == null) {
                    break;
                }
                if (source.equals(c.source)) {
                    return c;
                }
                buf.openModelCalls.addLast(c);
            }
        }
        return buf.openModelCalls.pollFirst();
    }

    private static LocalDateTime toLocal(long epochMs) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMs), ZONE);
    }

    private static String newDetailId() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private static String str(Map<String, ?> fields, String key) {
        Object v = fields.get(key);
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v);
        return s.isBlank() ? null : s;
    }

    private static Long longVal(Map<String, ?> fields, String key) {
        Object v = fields.get(key);
        if (v instanceof Number n) {
            return n.longValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Integer intVal(Map<String, ?> fields, String key) {
        Object v = fields.get(key);
        if (v instanceof Number n) {
            return n.intValue();
        }
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Integer.parseInt(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static Integer sumNullable(Integer a, int b) {
        return a == null ? b : a + b;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return null;
    }

    @FunctionalInterface
    private interface OfferCall {
        QueueOfferResult run();
    }

    private static final class TraceBuffer {
        final String traceId;
        /** Trace 创建时钉扎；不受后续 D13 切换影响。 */
        final CollectionProfile collectionProfile;
        final AtomicBoolean coreOffered = new AtomicBoolean(false);
        final ArrayDeque<OpenModelCall> openModelCalls = new ArrayDeque<>();
        String executionId;
        String agentType;
        String sessionId;
        String sessionTenantId;
        String orgId;
        String accountId;
        String peopleId;
        String staffId;
        long startedAtMs;
        int modelCallCount;
        int toolCallCount;
        Integer tokenPrompt;
        Integer tokenCompletion;
        boolean detailSampled;

        TraceBuffer(String traceId, CollectionProfile collectionProfile) {
            this.traceId = traceId;
            this.collectionProfile = Objects.requireNonNull(collectionProfile, "collectionProfile");
        }
    }

    private record OpenModelCall(String modelCallId, String source, String model, long startedAtMs) {}
}
