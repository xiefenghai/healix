package com.healix.agent.harness;

import com.healix.agent.assistant.react.PatientAssistantTools;
import com.healix.agent.react.StaffAgentTools;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.UndeclaredThrowableException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * DIRECT 与 MODEL 的统一工具执行入口（A5：预算强制 + SAME_TURN 去重）。
 * CLIENT_GONE / SSE_TIMEOUT 始终阻止新工具；maxToolCalls / deadline / TOOL_ROUNDS 受 enforce 控制。
 */
@Component
public class AgentToolInvoker {

    private static final Object DEDUPE_IN_PROGRESS = new Object();

    public record ToolCallRequest(String toolCode, String toolCallId, String argumentsJson) {}

    public record ToolCallResult(
            String toolCallId,
            String toolCode,
            String status,
            String text,
            String errorCode,
            String rejectionReason,
            RuntimeException thrown) {}

    private final AgentToolRegistry registry;
    private final Object[] beans;

    @Autowired
    public AgentToolInvoker(
            AgentToolRegistry registry, StaffAgentTools staffAgentTools, PatientAssistantTools patientAssistantTools) {
        this(registry, new Object[] {staffAgentTools, patientAssistantTools});
    }

    public static AgentToolInvoker forTests(AgentToolRegistry registry, Object... beans) {
        return new AgentToolInvoker(registry, beans == null ? new Object[0] : beans);
    }

    private AgentToolInvoker(AgentToolRegistry registry, Object[] beans) {
        this.registry = registry;
        this.beans = beans;
    }

    public String invokeDirect(String toolCode) {
        ToolCallResult result = invokeOne(toolCode, newId(), null, "DIRECT", true);
        if (result.thrown() != null) {
            throw result.thrown();
        }
        return result.text() == null ? "" : result.text();
    }

    public String invokeFromModel(ToolExecutionRequest request, Object memoryId) {
        String executionId = memoryId == null ? null : String.valueOf(memoryId);
        AgentExecutionContext byId = AgentExecutionContext.find(executionId);
        if (byId == null || byId.isClosed()) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current == null) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        if (current != byId || !Objects.equals(byId.executionId(), executionId)) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISMATCH, "EXECUTION_CONTEXT_MISMATCH");
        }
        String toolCode = request == null ? null : request.name();
        String toolCallId = request != null && StringUtils.hasText(request.id()) ? request.id() : newId();
        String arguments = request == null ? null : request.arguments();
        ToolCallResult result = invokeOne(toolCode, toolCallId, arguments, "MODEL", true);
        if (result.thrown() != null) {
            throw result.thrown();
        }
        if ("REJECTED".equals(result.status())
                && result.rejectionReason() != null
                && isAbortRejection(result.rejectionReason())) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.valueOf(result.rejectionReason()), result.rejectionReason());
        }
        if (result.text() != null) {
            return result.text();
        }
        if ("FAILED".equals(result.status()) || "DEDUPED".equals(result.status())) {
            return result.text() == null ? "ERROR: 这一步暂时没有完成，请稍后重试。" : result.text();
        }
        return "";
    }

    public List<ToolCallResult> invokeAll(List<ToolCallRequest> calls) {
        List<ToolCallResult> results = new ArrayList<>();
        if (calls == null) {
            return results;
        }
        for (ToolCallRequest call : calls) {
            if (call == null) {
                continue;
            }
            String id = StringUtils.hasText(call.toolCallId()) ? call.toolCallId() : newId();
            results.add(invokeOne(call.toolCode(), id, call.argumentsJson(), "DIRECT", false));
        }
        return results;
    }

    private ToolCallResult invokeOne(
            String toolCode, String toolCallId, String argumentsJson, String via, boolean rethrow) {
        AgentExecutionContext ctx = AgentExecutionContext.require();
        if (ctx.isClosed()) {
            return reject(toolCallId, toolCode, AgentAbortReason.CONTEXT_MISSING, rethrow);
        }
        AgentToolDefinition definition = registry == null ? null : registry.find(toolCode);
        if (definition == null) {
            ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_NOT_FOUND.name(), toolCallId);
            return reject(toolCallId, toolCode, AgentAbortReason.TOOL_NOT_FOUND, rethrow);
        }
        if (definition.agentType() == null || !definition.agentType().name().equals(ctx.agentType())) {
            ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_NOT_ALLOWED.name(), toolCallId);
            return reject(toolCallId, toolCode, AgentAbortReason.TOOL_NOT_ALLOWED, rethrow);
        }
        boolean allowed = "MODEL".equals(via)
                ? ctx.allowedTools().contains(toolCode)
                : ctx.allowedDirect().contains(toolCode);
        if (!allowed) {
            ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_NOT_ALLOWED.name(), toolCallId);
            return reject(toolCallId, toolCode, AgentAbortReason.TOOL_NOT_ALLOWED, rethrow);
        }
        if ("MODEL".equals(via) && !definition.modelVisible()) {
            ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_NOT_ALLOWED.name(), toolCallId);
            return reject(toolCallId, toolCode, AgentAbortReason.TOOL_NOT_ALLOWED, rethrow);
        }

        // A7：生命周期启动授权（与 markClientGone 原子互斥）→ 再走 A5 预算
        // 顺序：authorize → deadline/rounds → 前置/去重/参数 → tryReserve（拒绝不计 toolCalls）
        AgentAbortReason lifecycle = ctx.tryAuthorizeStart();
        if (lifecycle != null) {
            ctx.recordToolRejected(toolCode, via, lifecycle.name(), toolCallId);
            return reject(toolCallId, toolCode, lifecycle, rethrow);
        }
        AgentAbortReason budget = budgetBlock(ctx);
        if (budget != null) {
            ctx.recordBudgetExceeded(budget.name(), budgetValue(ctx, budget), budgetLimit(ctx, budget));
            ctx.recordToolRejected(toolCode, via, budget.name(), toolCallId);
            return reject(toolCallId, toolCode, budget, rethrow);
        }

        if (definition.requiresPatient() && !StringUtils.hasText(ctx.peopleId())) {
            ctx.recordToolRejected(toolCode, via, "PRECONDITION", toolCallId);
            return new ToolCallResult(
                    toolCallId, toolCode, "REJECTED", definition.missingPatientMessage(), null, "PRECONDITION", null);
        }
        if (definition.requiresImage() && !ctx.hasImage()) {
            ctx.recordToolRejected(toolCode, via, "PRECONDITION", toolCallId);
            return new ToolCallResult(
                    toolCallId, toolCode, "REJECTED", definition.missingImageMessage(), null, "PRECONDITION", null);
        }
        Object bean = beanFor(definition.method());
        if (bean == null) {
            ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_NOT_FOUND.name(), toolCallId);
            return reject(toolCallId, toolCode, AgentAbortReason.TOOL_NOT_FOUND, rethrow);
        }

        // SAME_TURN：命中不计 toolCalls；进行中重入返回 ERROR 字符串
        String dedupeKey = null;
        ConcurrentHashMap<String, Object> cache = ctx.dedupeCache();
        if (definition.dedupe() == AgentToolDedupe.SAME_TURN) {
            dedupeKey = fingerprint(ctx, definition.toolCode());
            Object existing = cache.putIfAbsent(dedupeKey, DEDUPE_IN_PROGRESS);
            if (existing == DEDUPE_IN_PROGRESS) {
                Map<String, Object> reentrant = new LinkedHashMap<>();
                reentrant.put("toolCode", toolCode);
                reentrant.put("via", via);
                reentrant.put("toolCallId", toolCallId == null ? "" : toolCallId);
                AgentExecutionLog.warn("TOOL_CALL_REENTRANT", reentrant);
                return new ToolCallResult(
                        toolCallId, toolCode, "REJECTED", "ERROR: 正在处理中", null, "REENTRANT", null);
            }
            if (existing instanceof String cached) {
                ctx.recordToolDeduped(toolCode, via, toolCallId);
                return new ToolCallResult(toolCallId, toolCode, "DEDUPED", cached, null, "SAME_TURN", null);
            }
        }

        if (!argumentsAreEmpty(argumentsJson)) {
            if (dedupeKey != null) {
                cache.remove(dedupeKey, DEDUPE_IN_PROGRESS);
            }
            ctx.recordToolRejected(toolCode, via, "ARGUMENTS", toolCallId);
            return new ToolCallResult(toolCallId, toolCode, "REJECTED", "ERROR: 参数无效", null, "ARGUMENTS", null);
        }

        boolean reserved = false;
        try {
            if (ctx.budget().enforce()) {
                int reservedCount = ctx.tryReserveToolCall(ctx.budget().maxToolCalls());
                if (reservedCount < 0) {
                    ctx.recordBudgetExceeded(
                            AgentAbortReason.TOOL_CALLS.name(), ctx.toolCalls(), ctx.budget().maxToolCalls());
                    ctx.recordToolRejected(toolCode, via, AgentAbortReason.TOOL_CALLS.name(), toolCallId);
                    return reject(toolCallId, toolCode, AgentAbortReason.TOOL_CALLS, rethrow);
                }
                reserved = true;
            } else {
                ctx.incrementToolCalls();
                reserved = true;
            }

            AgentModelSource frame = definition.category() == AgentToolCategory.LLM_VISION
                    ? AgentModelSource.TOOL_LLM_VISION
                    : AgentModelSource.TOOL_LLM_TEXT;
            AgentExecutionContext.ToolCallSpan span =
                    ctx.beginToolCall(toolCode, via, definition.effect().name(), ctx.toolRounds(), toolCallId);
            // 方案 R：长耗时 DRAFT_WRITE 启动前提示（已取得启动许可之后）
            if (definition.category() == AgentToolCategory.LLM_TEXT
                    && definition.effect() == AgentToolEffect.DRAFT_WRITE) {
                ctx.emitProgress("这一步通常需要 1～3 分钟；如果连接中断，结果会自动保存在本会话中。");
            }
            ctx.pushSource(frame);
            try {
                Object value = definition.method().invoke(bean);
                String text = value == null ? "" : String.valueOf(value);
                ctx.completeToolCall(span, "OK", text.length(), null, null, null, false, null);
                if (dedupeKey != null && shouldCache(text)) {
                    cache.put(dedupeKey, text);
                } else if (dedupeKey != null) {
                    cache.remove(dedupeKey, DEDUPE_IN_PROGRESS);
                }
                return new ToolCallResult(toolCallId, toolCode, "OK", text, null, null, null);
            } catch (Throwable error) {
                if (dedupeKey != null) {
                    cache.remove(dedupeKey, DEDUPE_IN_PROGRESS);
                }
                Throwable cause = unwrap(error);
                if (cause instanceof AgentExecutionAbortedException aborted) {
                    ctx.completeToolCall(
                            span,
                            "FAILED",
                            0,
                            null,
                            null,
                            aborted.getClass().getSimpleName(),
                            false,
                            aborted.reason().name());
                    return reject(toolCallId, toolCode, aborted.reason(), true);
                }
                String errorCode = null;
                if (cause instanceof BusinessException business) {
                    errorCode = String.valueOf(business.getCode());
                }
                ctx.completeToolCall(
                        span,
                        "FAILED",
                        0,
                        null,
                        null,
                        cause.getClass().getSimpleName(),
                        definition.effect() == AgentToolEffect.TEMPORARY_WRITE
                                || definition.effect() == AgentToolEffect.DRAFT_WRITE,
                        errorCode);
                AgentExecutionLog.diag("TOOL_CALL_FAILED", AgentExecutionLog.base(ctx), cause);
                if ("MODEL".equals(via)) {
                    String message = AgentErrors.toolResult(cause, "这一步");
                    return new ToolCallResult(toolCallId, toolCode, "FAILED", message, errorCode, null, null);
                }
                RuntimeException thrown = cause instanceof RuntimeException runtime
                        ? runtime
                        : new IllegalStateException(cause.getClass().getSimpleName());
                if (rethrow) {
                    return new ToolCallResult(toolCallId, toolCode, "FAILED", null, errorCode, null, thrown);
                }
                return new ToolCallResult(toolCallId, toolCode, "FAILED", null, errorCode, null, null);
            } finally {
                ctx.popSource();
            }
        } finally {
            if (!reserved && dedupeKey != null) {
                cache.remove(dedupeKey, DEDUPE_IN_PROGRESS);
            }
        }
    }

    private static boolean shouldCache(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        return !text.startsWith("ERROR:");
    }

    static String fingerprint(AgentExecutionContext ctx, String toolCode) {
        String people = StringUtils.hasText(ctx.peopleId()) ? ctx.peopleId() : "-";
        String tenant = ctx.tenantId() == null ? "" : ctx.tenantId();
        String raw = ctx.agentType()
                + "|"
                + ctx.executionId()
                + "|"
                + tenant
                + "|"
                + people
                + "|"
                + toolCode
                + "|{}";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig);
        } catch (NoSuchAlgorithmException e) {
            return Integer.toHexString(raw.hashCode());
        }
    }

    private static boolean isAbortRejection(String reason) {
        try {
            AgentAbortReason abort = AgentAbortReason.valueOf(reason);
            return abort == AgentAbortReason.TOOL_NOT_FOUND
                    || abort == AgentAbortReason.TOOL_NOT_ALLOWED
                    || abort == AgentAbortReason.TOOL_CALLS
                    || abort == AgentAbortReason.TOOL_ROUNDS
                    || abort == AgentAbortReason.DEADLINE
                    || abort == AgentAbortReason.CLIENT_GONE
                    || abort == AgentAbortReason.SSE_TIMEOUT
                    || abort == AgentAbortReason.CONTEXT_MISSING
                    || abort == AgentAbortReason.CONTEXT_MISMATCH
                    || abort == AgentAbortReason.PLANNER_REQUESTS;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static ToolCallResult reject(String toolCallId, String toolCode, AgentAbortReason reason, boolean rethrow) {
        RuntimeException thrown = rethrow ? new AgentExecutionAbortedException(reason, reason.name()) : null;
        return new ToolCallResult(toolCallId, toolCode, "REJECTED", null, null, reason.name(), thrown);
    }

    /**
     * A5 预算边界（不含 CLIENT_GONE：已由 {@link AgentExecutionContext#tryAuthorizeStart()} 处理）。
     * TOOL_CALLS / DEADLINE / TOOL_ROUNDS 仅 enforce=true 时拒绝，否则 BUDGET_WARN。
     * 此处只做观测性预检；enforce 下 toolCalls 上限以 tryReserve 为准，避免重复占用。
     */
    private static AgentAbortReason budgetBlock(AgentExecutionContext ctx) {
        AgentExecutionBudget budget = ctx.budget();
        boolean late = ctx.isPastDeadline();
        boolean overRounds = ctx.plannerRequests() > budget.maxToolRounds();
        boolean overCalls = !budget.enforce() && ctx.toolCalls() >= budget.maxToolCalls();
        if (!late && !overRounds && !overCalls) {
            return null;
        }
        if (!budget.enforce()) {
            if (ctx.toolCalls() >= budget.maxToolCalls()) {
                ctx.recordBudgetWarn("toolCalls", ctx.toolCalls(), budget.maxToolCalls());
            }
            if (late) {
                ctx.recordBudgetWarn("deadline", System.currentTimeMillis(), ctx.deadlineAtMs());
            }
            if (overRounds) {
                ctx.recordBudgetWarn("toolRounds", ctx.plannerRequests(), budget.maxToolRounds());
            }
            return null;
        }
        if (late) {
            return AgentAbortReason.DEADLINE;
        }
        if (overRounds) {
            return AgentAbortReason.TOOL_ROUNDS;
        }
        return null;
    }

    private static long budgetValue(AgentExecutionContext ctx, AgentAbortReason reason) {
        if (reason == AgentAbortReason.DEADLINE) {
            return System.currentTimeMillis();
        }
        if (reason == AgentAbortReason.TOOL_ROUNDS) {
            return ctx.plannerRequests();
        }
        return ctx.toolCalls();
    }

    private static long budgetLimit(AgentExecutionContext ctx, AgentAbortReason reason) {
        if (reason == AgentAbortReason.DEADLINE) {
            return ctx.deadlineAtMs();
        }
        if (reason == AgentAbortReason.TOOL_ROUNDS) {
            return ctx.budget().maxToolRounds();
        }
        return ctx.budget().maxToolCalls();
    }

    static boolean argumentsAreEmpty(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return true;
        }
        try {
            JsonNode node = JsonUtils.readTree(arguments.trim());
            return node != null && node.isObject() && node.size() == 0;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private Object beanFor(Method method) {
        if (method == null) {
            return null;
        }
        for (Object bean : beans) {
            if (bean != null && method.getDeclaringClass().isInstance(bean)) {
                return bean;
            }
        }
        return null;
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        for (int i = 0; i < 10 && current != null; i++) {
            if (current instanceof InvocationTargetException invocation && invocation.getCause() != null) {
                current = invocation.getCause();
                continue;
            }
            if (current instanceof UndeclaredThrowableException undeclared && undeclared.getCause() != null) {
                current = undeclared.getCause();
                continue;
            }
            if (current instanceof CompletionException completion && completion.getCause() != null) {
                current = completion.getCause();
                continue;
            }
            if (current instanceof ExecutionException execution && execution.getCause() != null) {
                current = execution.getCause();
                continue;
            }
            break;
        }
        return current == null ? error : current;
    }

    private static String newId() {
        return UUID.randomUUID().toString();
    }
}
