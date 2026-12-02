package com.healix.agent.harness;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 包装真实 Planner {@link ChatLanguageModel}：请求前强制/观测预算，响应后白名单复核。
 * A5：{@code enforce=true} 时 DEADLINE / PLANNER_REQUESTS 在真正发出前拒绝；
 * {@code enforce=false} 只记 BUDGET_WARN。CLIENT_GONE / SSE_TIMEOUT / 上下文缺失始终拦截。
 */
public final class PlannerChatModelGuard implements ChatLanguageModel {

    private final ChatLanguageModel delegate;
    private final AgentToolRegistry registry;

    public PlannerChatModelGuard(ChatLanguageModel delegate, AgentToolRegistry registry) {
        this.delegate = delegate;
        this.registry = registry;
    }

    public ChatLanguageModel delegate() {
        return delegate;
    }

    @Override
    public Response<AiMessage> generate(List<ChatMessage> messages) {
        return guarded(() -> delegate.generate(messages));
    }

    @Override
    public Response<AiMessage> generate(List<ChatMessage> messages, List<ToolSpecification> toolSpecifications) {
        return guarded(() -> delegate.generate(messages, toolSpecifications));
    }

    @Override
    public Response<AiMessage> generate(List<ChatMessage> messages, ToolSpecification toolSpecification) {
        return guarded(() -> delegate.generate(messages, toolSpecification));
    }

    private Response<AiMessage> guarded(java.util.function.Supplier<Response<AiMessage>> call) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null || ctx.isClosed()) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        // A7：与 Tool 共用原子启动授权；拒绝发生在 delegate.generate 与预算占用之前
        AgentAbortReason lifecycle = ctx.tryAuthorizeStart();
        if (lifecycle != null) {
            throw new AgentExecutionAbortedException(lifecycle, lifecycle.name());
        }
        boolean enforce = ctx.budget() != null && ctx.budget().enforce();
        if (ctx.isPastDeadline()) {
            if (enforce) {
                ctx.recordBudgetExceeded("DEADLINE", System.currentTimeMillis(), ctx.deadlineAtMs());
                throw new AgentExecutionAbortedException(AgentAbortReason.DEADLINE, "DEADLINE");
            }
            ctx.recordBudgetWarn("deadline", System.currentTimeMillis(), ctx.deadlineAtMs());
        }
        int maxPlanner = ctx.budget() == null ? Integer.MAX_VALUE : ctx.budget().maxPlannerRequests();

        ctx.pushSource(AgentModelSource.AGENT_PLANNER);
        try {
            if (enforce) {
                int reserved = ctx.tryReservePlannerRequest(maxPlanner);
                if (reserved < 0) {
                    ctx.recordBudgetExceeded("PLANNER_REQUESTS", ctx.plannerRequests(), maxPlanner);
                    throw new AgentExecutionAbortedException(
                            AgentAbortReason.PLANNER_REQUESTS, "PLANNER_REQUESTS");
                }
            } else {
                int plannerSoFar = ctx.plannerRequests();
                if (plannerSoFar >= maxPlanner) {
                    ctx.recordBudgetWarn("plannerRequests", plannerSoFar, maxPlanner);
                }
                // 观测模式：真正发出前仍计数（含最终回答）
                ctx.notePlannerRequest();
            }
            Response<AiMessage> response = call.get();
            return after(ctx, response);
        } finally {
            ctx.popSource();
        }
    }

    private Response<AiMessage> after(AgentExecutionContext ctx, Response<AiMessage> response) {
        if (response == null || response.content() == null || !response.content().hasToolExecutionRequests()) {
            return response;
        }
        Set<String> allowed = ctx.allowedTools();
        for (ToolExecutionRequest req : response.content().toolExecutionRequests()) {
            String name = req == null ? null : req.name();
            if (name == null || name.isBlank()) {
                rejectTool(ctx, name, AgentAbortReason.TOOL_NOT_FOUND, "blank");
            }
            AgentToolDefinition definition = registry == null ? null : registry.find(name);
            if (definition == null) {
                rejectTool(ctx, name, AgentAbortReason.TOOL_NOT_FOUND, "not_in_registry");
            }
            if (definition.agentType() == null || !definition.agentType().name().equals(ctx.agentType())) {
                rejectTool(ctx, name, AgentAbortReason.TOOL_NOT_ALLOWED, "other_agent");
            }
            if (!definition.modelVisible()) {
                rejectTool(ctx, name, AgentAbortReason.TOOL_NOT_ALLOWED, "hidden");
            }
            if (allowed == null || !allowed.contains(name)) {
                rejectTool(ctx, name, AgentAbortReason.TOOL_NOT_ALLOWED, "not_in_snapshot");
            }
        }
        ctx.incrementToolRounds();
        return response;
    }

    private static void rejectTool(
            AgentExecutionContext ctx, String tool, AgentAbortReason reason, String denyCause) {
        Map<String, Object> fields = AgentExecutionLog.base(ctx);
        fields.put("requestedTool", tool == null ? "" : tool);
        fields.put("reason", reason.name());
        fields.put("denyCause", denyCause);
        AgentExecutionLog.warn("TOOL_REQUEST_REJECTED", fields);
        throw new AgentExecutionAbortedException(reason, reason.name() + " " + tool);
    }
}
