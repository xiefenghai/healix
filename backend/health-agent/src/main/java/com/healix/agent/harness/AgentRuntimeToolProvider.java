package com.healix.agent.harness;

import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolSpecification;
import dev.langchain4j.agent.tool.ToolSpecifications;
import dev.langchain4j.service.tool.ToolExecutor;
import dev.langchain4j.service.tool.ToolProvider;
import dev.langchain4j.service.tool.ToolProviderRequest;
import dev.langchain4j.service.tool.ToolProviderResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 按当前执行快照的 {@code allowedTools} 提供模型可见工具；执行一律走 {@link AgentToolInvoker}。
 */
public final class AgentRuntimeToolProvider implements ToolProvider {

    private final AgentToolRegistry registry;
    private final AgentToolInvoker invoker;
    private final AgentTypeEnum agentType;

    public AgentRuntimeToolProvider(
            AgentToolRegistry registry, AgentToolInvoker invoker, AgentTypeEnum agentType) {
        this.registry = registry;
        this.invoker = invoker;
        this.agentType = agentType;
    }

    @Override
    public ToolProviderResult provideTools(ToolProviderRequest request) {
        Object mid = request == null ? null : request.chatMemoryId();
        if (mid == null || String.valueOf(mid).isBlank()) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        String executionId = String.valueOf(mid);
        AgentExecutionContext ctx = AgentExecutionContext.find(executionId);
        if (ctx == null || ctx.isClosed()) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current == null) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISSING, "EXECUTION_CONTEXT_MISSING");
        }
        if (current != ctx || !executionId.equals(ctx.executionId())) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISMATCH, "EXECUTION_CONTEXT_MISMATCH");
        }
        if (agentType != null && !agentType.name().equals(ctx.agentType())) {
            throw new AgentExecutionAbortedException(
                    AgentAbortReason.CONTEXT_MISMATCH, "EXECUTION_CONTEXT_MISMATCH");
        }

        Set<String> allowed = ctx.allowedTools();
        ToolProviderResult.Builder builder = ToolProviderResult.builder();
        List<String> tools = new ArrayList<>();
        if (registry != null && allowed != null) {
            for (String toolCode : allowed) {
                AgentToolDefinition definition = registry.find(toolCode);
                if (definition == null || !definition.modelVisible()) {
                    continue;
                }
                if (agentType != null && definition.agentType() != agentType) {
                    continue;
                }
                if (definition.method() == null || !definition.method().isAnnotationPresent(Tool.class)) {
                    continue;
                }
                ToolSpecification spec = ToolSpecifications.toolSpecificationFrom(definition.method());
                ToolExecutor executor = (toolRequest, memoryId) -> invoker.invokeFromModel(toolRequest, memoryId);
                builder.add(spec, executor);
                tools.add(toolCode);
            }
        }
        java.util.Map<String, Object> fields = AgentExecutionLog.base(ctx);
        fields.put("count", tools.size());
        if (!tools.isEmpty()) {
            fields.put("tools", String.join(",", tools));
        }
        AgentExecutionLog.info("TOOLS_PROVIDED", fields);
        return builder.build();
    }
}
