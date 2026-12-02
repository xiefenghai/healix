package com.healix.agent.harness;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.slf4j.MDC;

/**
 * 一次 Agent 执行的上下文（设计 A1 / 3.2）。
 *
 * <p>主通道：executionId 登记表；辅通道：ThreadLocal {@link #current()}。入口 open，finally close。
 * A2 在入口写入 allowedTools 快照；去重强制与 Planner 包装仍在后续步骤。
 */
public final class AgentExecutionContext {

    public static final String MDC_TRACE_ID = "traceId";
    public static final String MDC_EXECUTION_ID = "executionId";
    public static final String MDC_AGENT_TYPE = "agentType";

    private static final ThreadLocal<AgentExecutionContext> CURRENT = new ThreadLocal<>();
    private static final ConcurrentHashMap<String, AgentExecutionContext> REGISTRY = new ConcurrentHashMap<>();

    private final String executionId;
    private final String traceId;
    private final String agentType;
    private final String tenantId;
    private final String orgId;
    private final String staffId;
    private final String accountId;
    private final String peopleId;
    private final String sessionId;
    private final boolean inCare;
    private final Set<String> roles;
    private final AgentExecutionBudget budget;
    private final long startedAtMs;
    private final long deadlineAtMs;

    private final AtomicInteger plannerRequests = new AtomicInteger();
    private final AtomicInteger nestedLlmRequests = new AtomicInteger();
    private final AtomicInteger visionRequests = new AtomicInteger();
    private final AtomicInteger toolCalls = new AtomicInteger();
    private final AtomicInteger rejectedCalls = new AtomicInteger();
    private final AtomicInteger dedupeHits = new AtomicInteger();
    private final AtomicInteger toolRounds = new AtomicInteger();

    private final Deque<AgentModelSource> sourceStack = new ArrayDeque<>();
    private final List<String> writes = Collections.synchronizedList(new ArrayList<>());
    private final ConcurrentHashMap<String, Object> dedupeCache = new ConcurrentHashMap<>();
    private final Object snapshotLock = new Object();
    private volatile ToolGrant toolGrant;
    private final boolean hasImage;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean clientGone = new AtomicBoolean(false);
    private volatile String closeReason;
    private volatile AgentAbortReason abortReason = AgentAbortReason.NONE;

    /**
     * A7：单次 execution 内「连接关闭」与「操作启动授权」共用的协调锁。
     * 仅包裹授权判定，不包裹工具/模型执行体。
     */
    private final Object lifecycleGate = new Object();

    /**
     * A7 回滚开关快照：false 时仍可观测 SSE_CLOSED，但不拒绝新 Tool / Planner。
     * 在 {@link #open} 时写入，执行中不变。
     */
    private final boolean clientGoneGuard;

    private BooleanSupplier clientGoneSignal = () -> false;
    private Supplier<String> clientCloseReason = () -> null;
    private volatile java.util.function.Consumer<String> progressEmitter;

    private String previousMdcTrace;
    private String previousMdcExecution;
    private String previousMdcAgentType;

    private AgentExecutionContext(Builder b) {
        this.executionId = b.executionId;
        this.traceId = b.traceId;
        this.agentType = b.agentType;
        this.tenantId = b.tenantId;
        this.orgId = b.orgId;
        this.staffId = b.staffId;
        this.accountId = b.accountId;
        this.peopleId = b.peopleId;
        this.sessionId = b.sessionId;
        this.inCare = b.inCare;
        this.roles = b.roles == null ? Set.of() : Set.copyOf(b.roles);
        this.hasImage = b.hasImage;
        this.budget = b.budget;
        this.startedAtMs = b.startedAtMs;
        this.deadlineAtMs = b.startedAtMs + b.budget.deadlineMs();
        this.clientGoneGuard = b.clientGoneGuard;
        this.clientGoneSignal = b.clientGoneSignal == null ? () -> false : b.clientGoneSignal;
        this.clientCloseReason = b.clientCloseReason == null ? () -> null : b.clientCloseReason;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 创建、登记、绑定 current() 与 MDC，并记 REQUEST_RECEIVED。 */
    public static AgentExecutionContext open(Builder builder) {
        Objects.requireNonNull(builder, "builder");
        Objects.requireNonNull(builder.agentType, "agentType");
        Objects.requireNonNull(builder.budget, "budget");
        if (builder.executionId == null || builder.executionId.isBlank()) {
            builder.executionId = UUID.randomUUID().toString();
        }
        if (builder.traceId == null || builder.traceId.isBlank()) {
            builder.traceId = UUID.randomUUID().toString().replace("-", "");
        }
        if (builder.startedAtMs <= 0) {
            builder.startedAtMs = System.currentTimeMillis();
        }
        AgentExecutionContext ctx = new AgentExecutionContext(builder);
        AgentExecutionContext previous = REGISTRY.putIfAbsent(ctx.executionId, ctx);
        if (previous != null) {
            throw new IllegalStateException("duplicate executionId=" + ctx.executionId);
        }
        ctx.bindThread();
        Map<String, Object> fields = AgentExecutionLog.base(ctx);
        fields.put("hasPatient", ctx.peopleId != null && !ctx.peopleId.isBlank());
        fields.put("hasImage", builder.hasImage);
        if (builder.capabilityHint != null) {
            fields.put("capability", builder.capabilityHint);
        }
        if (builder.topic != null) {
            fields.put("topic", builder.topic);
        }
        fields.put("inCare", ctx.inCare);
        if (!ctx.roles.isEmpty()) {
            fields.put("roles", String.join(",", ctx.roles));
        }
        AgentExecutionLog.info("REQUEST_RECEIVED", fields);
        return ctx;
    }

    public static AgentExecutionContext current() {
        return CURRENT.get();
    }

    public static AgentExecutionContext require() {
        AgentExecutionContext ctx = CURRENT.get();
        if (ctx == null) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        return ctx;
    }

    public static AgentExecutionContext find(String executionId) {
        if (executionId == null) {
            return null;
        }
        return REGISTRY.get(executionId);
    }

    public static int registrySize() {
        return REGISTRY.size();
    }

    private void bindThread() {
        previousMdcTrace = MDC.get(MDC_TRACE_ID);
        previousMdcExecution = MDC.get(MDC_EXECUTION_ID);
        previousMdcAgentType = MDC.get(MDC_AGENT_TYPE);
        CURRENT.set(this);
        MDC.put(MDC_TRACE_ID, traceId);
        MDC.put(MDC_EXECUTION_ID, executionId);
        MDC.put(MDC_AGENT_TYPE, agentType);
    }

    private void unbindThread() {
        if (CURRENT.get() == this) {
            CURRENT.remove();
        }
        restoreMdc(MDC_TRACE_ID, previousMdcTrace);
        restoreMdc(MDC_EXECUTION_ID, previousMdcExecution);
        restoreMdc(MDC_AGENT_TYPE, previousMdcAgentType);
    }

    private static void restoreMdc(String key, String previous) {
        if (previous == null) {
            MDC.remove(key);
        } else {
            MDC.put(key, previous);
        }
    }

    /**
     * 结束执行：注销登记表、解绑 ThreadLocal/MDC，记 EXECUTION_COMPLETED 或 EXECUTION_FAILED。
     * 可重复调用，仅首次生效。
     */
    public void close(AgentAbortReason statusReason, String detailReason) {
        synchronized (snapshotLock) {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
        }
        refreshClientGone();
        AgentAbortReason reason = statusReason == null ? AgentAbortReason.COMPLETED : statusReason;
        if (this.abortReason == AgentAbortReason.NONE) {
            this.abortReason = reason;
        }
        boolean failed = reason == AgentAbortReason.FAILED
                || reason == AgentAbortReason.CONTEXT_MISSING
                || reason == AgentAbortReason.CONTEXT_MISMATCH;
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("status", failed ? "FAILED" : "COMPLETED");
        fields.put("reason", this.abortReason.name());
        if (detailReason != null && !detailReason.isBlank()) {
            fields.put("detail", AgentExecutionLog.redact(detailReason));
        }
        if (closeReason != null) {
            fields.put("closeReason", closeReason);
        }
        fields.put("latencyMs", System.currentTimeMillis() - startedAtMs);
        fields.put("plannerRequests", plannerRequests.get());
        fields.put("nestedLlmRequests", nestedLlmRequests.get());
        fields.put("visionRequests", visionRequests.get());
        fields.put("totalModelRequests", totalModelRequests());
        fields.put("toolCalls", toolCalls.get());
        fields.put("rejectedCalls", rejectedCalls.get());
        fields.put("dedupeHits", dedupeHits.get());
        fields.put("toolRounds", toolRounds.get());
        if (!writes.isEmpty()) {
            fields.put("writes", String.join(",", writes));
        }
        REGISTRY.remove(executionId, this);
        fields.put("registrySize", REGISTRY.size());
        if (failed) {
            AgentExecutionLog.error("EXECUTION_FAILED", fields);
        } else {
            AgentExecutionLog.info("EXECUTION_COMPLETED", fields);
        }
        maybeSoftBudgetWarnTotal();
        unbindThread();
    }

    public void closeCompleted() {
        close(AgentAbortReason.COMPLETED, null);
    }

    // --- identity ---

    public String executionId() {
        return executionId;
    }

    public String traceId() {
        return traceId;
    }

    public String agentType() {
        return agentType;
    }

    public String tenantId() {
        return tenantId;
    }

    public String orgId() {
        return orgId;
    }

    public String staffId() {
        return staffId;
    }

    public String accountId() {
        return accountId;
    }

    public String peopleId() {
        return peopleId;
    }

    public String sessionId() {
        return sessionId;
    }

    public boolean inCare() {
        return inCare;
    }

    public boolean hasImage() {
        return hasImage;
    }

    public Set<String> roles() {
        return roles;
    }

    public AgentExecutionBudget budget() {
        return budget;
    }

    public long startedAtMs() {
        return startedAtMs;
    }

    public long deadlineAtMs() {
        return deadlineAtMs;
    }

    public boolean isClosed() {
        return closed.get();
    }

    public AgentAbortReason abortReason() {
        return abortReason;
    }

    public void markAbortReason(AgentAbortReason reason) {
        if (reason != null && reason != AgentAbortReason.NONE) {
            this.abortReason = reason;
        }
    }

    public Set<String> allowedTools() {
        ToolGrant grant = toolGrant;
        return grant == null ? Set.of() : grant.allowedTools();
    }

    public Set<String> allowedDirect() {
        ToolGrant grant = toolGrant;
        return grant == null ? Set.of() : grant.allowedDirect();
    }

    /**
     * 一次执行只成功写入一次，且两个集合同时可见。关闭后拒绝。重复写入抛 {@link IllegalStateException}。
     */
    public void replaceAllowedTools(Set<String> modelVisible, Set<String> direct) {
        ToolGrant next = new ToolGrant(
                modelVisible == null ? Set.of() : Set.copyOf(modelVisible),
                direct == null ? Set.of() : Set.copyOf(direct));
        synchronized (snapshotLock) {
            if (closed.get()) {
                throw new IllegalStateException("execution closed");
            }
            if (toolGrant != null) {
                throw new IllegalStateException("tool snapshot already set");
            }
            toolGrant = next;
        }
    }

    public ConcurrentHashMap<String, Object> dedupeCache() {
        return dedupeCache;
    }

    // --- clientGone / deadline（A1 观测；A7 原子启动授权） ---

    public void attachClientSignal(BooleanSupplier gone, Supplier<String> reason) {
        if (gone != null) {
            this.clientGoneSignal = gone;
        }
        if (reason != null) {
            this.clientCloseReason = reason;
        }
    }

    public void attachProgressEmitter(java.util.function.Consumer<String> emitter) {
        this.progressEmitter = emitter;
    }

    public void emitProgress(String message) {
        java.util.function.Consumer<String> emitter = progressEmitter;
        if (emitter == null || message == null || message.isBlank()) {
            return;
        }
        try {
            emitter.accept(message);
        } catch (Exception ignored) {
            // 进度推送失败不中断执行
        }
    }

    public boolean clientGoneGuardEnabled() {
        return clientGoneGuard;
    }

    /**
     * A7：拉取 SSE 信号并（若 abortive）标记 clientGone。幂等。
     * 仅观测/收尾使用；新操作启动请用 {@link #tryAuthorizeStart()}。
     */
    public boolean refreshClientGone() {
        synchronized (lifecycleGate) {
            pullClientSignalUnlocked();
            return clientGone.get();
        }
    }

    /**
     * A7：SSE 回调主动推送关闭。与 {@link #tryAuthorizeStart()} 共用 {@link #lifecycleGate}。
     * 仅 abortive 原因（CLIENT_GONE / SSE_TIMEOUT）生效；COMPLETED 忽略。幂等，首次原因胜出。
     *
     * @return true 表示本次首次标记为断开
     */
    public boolean markClientGone(String reason) {
        if (!isAbortiveCloseReason(reason)) {
            return false;
        }
        synchronized (lifecycleGate) {
            return markClientGoneUnlocked(reason);
        }
    }

    /**
     * A7 原子启动授权：工具（DIRECT/MODEL，含 READ_ONLY）与 Planner 新请求共用。
     *
     * <p>与 {@link #markClientGone(String)} 互斥。先取得许可则视为已启动，后续断开不撤销；
     * 先断开则后续许可一律拒绝。不长期持锁包裹执行体。
     *
     * <p>{@code clientGoneGuard=false} 时只刷新观测状态，始终返回 null（放行）。
     *
     * @return null=已授权；否则为 CLIENT_GONE 或 SSE_TIMEOUT
     */
    public AgentAbortReason tryAuthorizeStart() {
        synchronized (lifecycleGate) {
            pullClientSignalUnlocked();
            if (!clientGone.get()) {
                return null;
            }
            if (!clientGoneGuard) {
                return null;
            }
            return abortReasonForClose();
        }
    }

    public boolean isClientGone() {
        return refreshClientGone();
    }

    public String clientCloseReasonValue() {
        return closeReason;
    }

    public boolean isPastDeadline() {
        return System.currentTimeMillis() >= deadlineAtMs;
    }

    private void pullClientSignalUnlocked() {
        boolean gone = false;
        try {
            gone = clientGoneSignal.getAsBoolean();
        } catch (Exception ignored) {
            // 信号读取失败不视为断开
        }
        if (!gone) {
            return;
        }
        String reason = null;
        try {
            reason = clientCloseReason.get();
        } catch (Exception ignored) {
            // ignore
        }
        // 信号为 true 表示 abortive 关闭；COMPLETED 由通道侧不置位信号
        if ("COMPLETED".equals(reason)) {
            return;
        }
        if (reason == null || reason.isBlank()) {
            reason = "CLIENT_GONE";
        }
        markClientGoneUnlocked(reason);
    }

    private boolean markClientGoneUnlocked(String reason) {
        String normalized = normalizeCloseReason(reason);
        if (!clientGone.compareAndSet(false, true)) {
            return false;
        }
        this.closeReason = normalized;
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("closeReason", normalized);
        AgentExecutionLog.info("SSE_CLOSED", fields);
        if ("SSE_TIMEOUT".equals(normalized)) {
            markAbortReason(AgentAbortReason.SSE_TIMEOUT);
        } else {
            markAbortReason(AgentAbortReason.CLIENT_GONE);
        }
        return true;
    }

    private AgentAbortReason abortReasonForClose() {
        return "SSE_TIMEOUT".equals(closeReason) ? AgentAbortReason.SSE_TIMEOUT : AgentAbortReason.CLIENT_GONE;
    }

    public static boolean isAbortiveCloseReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return false;
        }
        String r = reason.trim();
        return "CLIENT_GONE".equals(r) || "SSE_TIMEOUT".equals(r) || "SEND_FAILED".equals(r);
    }

    static String normalizeCloseReason(String reason) {
        if (reason == null || reason.isBlank()) {
            return "CLIENT_GONE";
        }
        String r = reason.trim();
        if ("SSE_TIMEOUT".equals(r)) {
            return "SSE_TIMEOUT";
        }
        // SEND_FAILED 与其它 abortive 统一记 CLIENT_GONE（设计 6.5）
        return "CLIENT_GONE";
    }

    // --- counters ---

    public int plannerRequests() {
        return plannerRequests.get();
    }

    public int nestedLlmRequests() {
        return nestedLlmRequests.get();
    }

    public int visionRequests() {
        return visionRequests.get();
    }

    public int toolCalls() {
        return toolCalls.get();
    }

    public int rejectedCalls() {
        return rejectedCalls.get();
    }

    public int dedupeHits() {
        return dedupeHits.get();
    }

    public int toolRounds() {
        return toolRounds.get();
    }

    public int totalModelRequests() {
        return plannerRequests.get() + nestedLlmRequests.get() + visionRequests.get();
    }

    public int incrementPlannerRequests() {
        return plannerRequests.incrementAndGet();
    }

    public int incrementNestedLlmRequests() {
        return nestedLlmRequests.incrementAndGet();
    }

    public int incrementVisionRequests() {
        return visionRequests.incrementAndGet();
    }

    public int incrementToolCalls() {
        return toolCalls.incrementAndGet();
    }

    /**
     * 在 enforce 模式下原子占用一次 toolCalls 名额。
     * @return 占用后的计数；若已达上限返回 -1（未占用）
     */
    public int tryReserveToolCall(int maxToolCalls) {
        for (;;) {
            int current = toolCalls.get();
            if (current >= maxToolCalls) {
                return -1;
            }
            if (toolCalls.compareAndSet(current, current + 1)) {
                return current + 1;
            }
        }
    }

    public int incrementRejectedCalls() {
        return rejectedCalls.incrementAndGet();
    }

    public int incrementDedupeHits() {
        return dedupeHits.incrementAndGet();
    }

    public void recordToolDeduped(String toolCode, String via, String toolCallId) {
        incrementDedupeHits();
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("toolCode", toolCode);
        fields.put("via", via);
        fields.put("status", "DEDUPED");
        fields.put("reason", "SAME_TURN");
        if (toolCallId != null && !toolCallId.isBlank()) {
            fields.put("toolCallId", toolCallId);
        }
        AgentExecutionLog.info("TOOL_CALL_DEDUPED", fields);
    }

    public int incrementToolRounds() {
        return toolRounds.incrementAndGet();
    }

    public void recordWrite(String toolCode, String effect, String status) {
        writes.add(toolCode + ":" + effect + ":" + status);
    }

    // --- source stack ---

    public void pushSource(AgentModelSource source) {
        if (source != null) {
            sourceStack.push(source);
        }
    }

    public void popSource() {
        if (!sourceStack.isEmpty()) {
            sourceStack.pop();
        }
    }

    public AgentModelSource currentSource() {
        AgentModelSource top = sourceStack.peek();
        return top == null ? AgentModelSource.GENERAL_LLM : top;
    }

    public boolean inToolFrame() {
        AgentModelSource top = sourceStack.peek();
        return top == AgentModelSource.TOOL_LLM_TEXT || top == AgentModelSource.TOOL_LLM_VISION;
    }

    // --- model / tool event APIs（供 A3/A4 与 LlmClient 观测） ---

    /**
     * 记录模型请求日志。计数请用 {@link #notePlannerRequest()} / {@link #noteNestedTextLlm()} /
     * {@link #noteVisionLlm()}，避免与 A4 Planner 包装重复计数。
     */
    public void recordModelRequest(AgentModelSource source, String model, Integer toolSpecCount) {
        AgentModelSource s = source == null ? currentSource() : source;
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("source", s.name());
        if (model != null) {
            fields.put("model", model);
        }
        if (toolSpecCount != null) {
            fields.put("toolSpecCount", toolSpecCount);
        }
        AgentExecutionLog.info("MODEL_REQUEST", fields);
    }

    public int notePlannerRequest() {
        int n = incrementPlannerRequests();
        return n;
    }

    /**
     * enforce 模式下原子占用一次 plannerRequests 名额（含最终回答）。
     * @return 占用后的计数；已达上限返回 -1（未占用）
     */
    public int tryReservePlannerRequest(int maxPlannerRequests) {
        for (;;) {
            int current = plannerRequests.get();
            if (current >= maxPlannerRequests) {
                return -1;
            }
            if (plannerRequests.compareAndSet(current, current + 1)) {
                return current + 1;
            }
        }
    }

    public int noteNestedTextLlm() {
        int n = incrementNestedLlmRequests();
        softWarnNested("nestedLlmRequests", n, budget.softNestedLlmRequests());
        return n;
    }

    public int noteVisionLlm() {
        int n = incrementVisionRequests();
        softWarnNested("visionRequests", n, budget.softVisionRequests());
        return n;
    }

    public void recordModelResponse(
            AgentModelSource source,
            String model,
            long latencyMs,
            Integer tokenIn,
            Integer tokenOut,
            String finishReason) {
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("source", (source == null ? currentSource() : source).name());
        if (model != null) {
            fields.put("model", model);
        }
        fields.put("latencyMs", latencyMs);
        if (tokenIn != null) {
            fields.put("tokenIn", tokenIn);
        }
        if (tokenOut != null) {
            fields.put("tokenOut", tokenOut);
        }
        if (finishReason != null) {
            fields.put("finishReason", finishReason);
        }
        AgentExecutionLog.info("MODEL_RESPONSE", fields);
    }

    public void recordModelError(AgentModelSource source, String model, long latencyMs, String exceptionClass) {
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("source", (source == null ? currentSource() : source).name());
        if (model != null) {
            fields.put("model", model);
        }
        fields.put("latencyMs", latencyMs);
        if (exceptionClass != null) {
            fields.put("exceptionClass", exceptionClass);
        }
        AgentExecutionLog.warn("MODEL_ERROR", fields);
    }

    public void recordVisionRequest(String scene, long latencyMs, boolean ok) {
        noteVisionLlm();
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("source", AgentModelSource.TOOL_LLM_VISION.name());
        if (scene != null) {
            fields.put("scene", scene);
        }
        fields.put("latencyMs", latencyMs);
        fields.put("ok", ok);
        AgentExecutionLog.info("VISION_REQUEST", fields);
    }

    public ToolCallSpan beginToolCall(String toolCode, String via, String effect, int round) {
        return beginToolCall(toolCode, via, effect, round, null);
    }

    public ToolCallSpan beginToolCall(String toolCode, String via, String effect, int round, String toolCallId) {
        long started = System.currentTimeMillis();
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("toolCode", toolCode);
        fields.put("via", via);
        if (effect != null) {
            fields.put("effect", effect);
        }
        fields.put("round", round);
        fields.put("status", "STARTED");
        fields.put("timestamp", started);
        fields.put("startedAt", started);
        if (toolCallId != null && !toolCallId.isBlank()) {
            fields.put("toolCallId", toolCallId);
        }
        AgentExecutionLog.info("TOOL_CALL_STARTED", fields);
        return new ToolCallSpan(toolCode, via, effect, round, started, toolCallId);
    }

    public void completeToolCall(
            ToolCallSpan span,
            String status,
            Integer resultChars,
            Integer nestedLlm,
            Integer vision,
            String exceptionClass,
            boolean partialWritePossible) {
        completeToolCall(span, status, resultChars, nestedLlm, vision, exceptionClass, partialWritePossible, null);
    }

    public void completeToolCall(
            ToolCallSpan span,
            String status,
            Integer resultChars,
            Integer nestedLlm,
            Integer vision,
            String exceptionClass,
            boolean partialWritePossible,
            String errorCode) {
        if (span == null) {
            return;
        }
        long ended = System.currentTimeMillis();
        long latency = ended - span.startedAtMs();
        boolean afterDeadline = ended >= deadlineAtMs;
        boolean afterClientGone = clientGone.get();
        if ("OK".equals(status) || "ERROR".equals(status) || "FAILED".equals(status)) {
            // 真正进入执行的次数由调用方在 invoke 前 incrementToolCalls；此处只记日志
        }
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("toolCode", span.toolCode());
        fields.put("via", span.via());
        if (span.effect() != null) {
            fields.put("effect", span.effect());
        }
        fields.put("round", span.round());
        fields.put("startedAt", span.startedAtMs());
        fields.put("endedAt", ended);
        fields.put("latencyMs", latency);
        fields.put("durationMs", latency);
        fields.put("status", status);
        if (span.toolCallId() != null && !span.toolCallId().isBlank()) {
            fields.put("toolCallId", span.toolCallId());
        }
        if (resultChars != null) {
            fields.put("resultChars", resultChars);
        }
        if (nestedLlm != null) {
            fields.put("nestedLlm", nestedLlm);
        }
        if (vision != null) {
            fields.put("vision", vision);
        }
        if (exceptionClass != null) {
            fields.put("exceptionClass", exceptionClass);
        }
        if (errorCode != null && !errorCode.isBlank()) {
            fields.put("errorCode", errorCode);
        }
        fields.put("afterDeadline", afterDeadline);
        fields.put("afterClientGone", afterClientGone);
        if (partialWritePossible) {
            fields.put("partialWritePossible", true);
        }
        String event = "FAILED".equals(status) || "ERROR".equals(status) ? "TOOL_CALL_FAILED" : "TOOL_CALL_COMPLETED";
        if ("FAILED".equals(status) || "ERROR".equals(status)) {
            AgentExecutionLog.warn(event, fields);
        } else {
            AgentExecutionLog.info(event, fields);
        }
        if (span.effect() != null
                && ("TEMPORARY_WRITE".equals(span.effect()) || "DRAFT_WRITE".equals(span.effect()))) {
            recordWrite(span.toolCode(), span.effect(), status);
        }
    }

    public void recordToolRejected(String toolCode, String via, String reason) {
        recordToolRejected(toolCode, via, reason, null);
    }

    public void recordToolRejected(String toolCode, String via, String reason, String toolCallId) {
        incrementRejectedCalls();
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("toolCode", toolCode);
        fields.put("via", via);
        fields.put("status", "REJECTED");
        fields.put("reason", reason);
        fields.put("rejectionReason", reason);
        fields.put("timestamp", System.currentTimeMillis());
        if (toolCallId != null && !toolCallId.isBlank()) {
            fields.put("toolCallId", toolCallId);
        }
        AgentExecutionLog.warn("TOOL_CALL_REJECTED", fields);
    }

    public void recordBudgetExceeded(String item, long value, long limit) {
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("item", item);
        fields.put("value", value);
        fields.put("limit", limit);
        AgentExecutionLog.warn("BUDGET_EXCEEDED", fields);
    }

    public void recordBudgetWarn(String item, long value, long limit) {
        Map<String, Object> fields = AgentExecutionLog.base(this);
        fields.put("item", item);
        fields.put("value", value);
        fields.put("limit", limit);
        AgentExecutionLog.warn("BUDGET_WARN", fields);
    }

    private void softWarnNested(String item, int value, int limit) {
        if (limit >= 0 && value > limit) {
            recordBudgetWarn(item, value, limit);
        }
    }

    private void maybeSoftBudgetWarnTotal() {
        int total = totalModelRequests();
        int limit = budget.softTotalModelRequests();
        if (limit >= 0 && total > limit) {
            recordBudgetWarn("totalModelRequests", total, limit);
        }
    }

    /** 一次工具调用的时间跨度句柄。两个集合同时发布，读者不会看到只更新了一半的快照。 */
    private record ToolGrant(Set<String> allowedTools, Set<String> allowedDirect) {}

    /** 一次工具调用的时间跨度句柄。 */
    public record ToolCallSpan(
            String toolCode, String via, String effect, int round, long startedAtMs, String toolCallId) {}

    public static final class Builder {
        private String executionId;
        private String traceId;
        private String agentType;
        private String tenantId;
        private String orgId;
        private String staffId;
        private String accountId;
        private String peopleId;
        private String sessionId;
        private boolean inCare;
        private Set<String> roles;
        private AgentExecutionBudget budget;
        private long startedAtMs;
        private BooleanSupplier clientGoneSignal;
        private Supplier<String> clientCloseReason;
        /** A7 默认 true；false 回滚为不拒绝新操作。 */
        private boolean clientGoneGuard = true;
        private boolean hasImage;
        private String capabilityHint;
        private String topic;

        public Builder executionId(String executionId) {
            this.executionId = executionId;
            return this;
        }

        public Builder traceId(String traceId) {
            this.traceId = traceId;
            return this;
        }

        public Builder agentType(String agentType) {
            this.agentType = agentType;
            return this;
        }

        public Builder tenantId(String tenantId) {
            this.tenantId = tenantId;
            return this;
        }

        public Builder orgId(String orgId) {
            this.orgId = orgId;
            return this;
        }

        public Builder staffId(String staffId) {
            this.staffId = staffId;
            return this;
        }

        public Builder accountId(String accountId) {
            this.accountId = accountId;
            return this;
        }

        public Builder peopleId(String peopleId) {
            this.peopleId = peopleId;
            return this;
        }

        public Builder sessionId(String sessionId) {
            this.sessionId = sessionId;
            return this;
        }

        public Builder inCare(boolean inCare) {
            this.inCare = inCare;
            return this;
        }

        public Builder roles(Set<String> roles) {
            this.roles = roles;
            return this;
        }

        public Builder budget(AgentExecutionBudget budget) {
            this.budget = budget;
            return this;
        }

        public Builder startedAtMs(long startedAtMs) {
            this.startedAtMs = startedAtMs;
            return this;
        }

        public Builder clientGoneSignal(BooleanSupplier clientGoneSignal) {
            this.clientGoneSignal = clientGoneSignal;
            return this;
        }

        public Builder clientCloseReason(Supplier<String> clientCloseReason) {
            this.clientCloseReason = clientCloseReason;
            return this;
        }

        public Builder clientGoneGuard(boolean clientGoneGuard) {
            this.clientGoneGuard = clientGoneGuard;
            return this;
        }

        public Builder hasImage(boolean hasImage) {
            this.hasImage = hasImage;
            return this;
        }

        public Builder capabilityHint(String capabilityHint) {
            this.capabilityHint = capabilityHint;
            return this;
        }

        public Builder topic(String topic) {
            this.topic = topic;
            return this;
        }
    }
}
