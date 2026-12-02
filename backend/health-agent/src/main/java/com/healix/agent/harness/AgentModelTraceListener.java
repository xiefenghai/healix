package com.healix.agent.harness;

import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequest;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponse;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import org.springframework.stereotype.Component;

/**
 * 模型请求/响应/错误观测。不拦截；不写 Prompt 或健康数据原文。
 * 按 {@link AgentExecutionContext#currentSource()} 区分 PLANNER / TOOL_LLM_*。
 */
@Component
public class AgentModelTraceListener implements ChatModelListener {

    private static final Object ATTR_STARTED = new Object();

    @Override
    public void onRequest(ChatModelRequestContext requestContext) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null || ctx.isClosed() || requestContext == null) {
            return;
        }
        requestContext.attributes().put(ATTR_STARTED, System.currentTimeMillis());
        AgentModelSource source = ctx.currentSource();
        ChatModelRequest req = requestContext.request();
        String model = req == null ? null : req.model();
        Integer toolSpecCount = null;
        if (req != null && req.toolSpecifications() != null) {
            toolSpecCount = req.toolSpecifications().size();
        }
        ctx.recordModelRequest(source, model, toolSpecCount);
    }

    @Override
    public void onResponse(ChatModelResponseContext responseContext) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null || ctx.isClosed() || responseContext == null) {
            return;
        }
        long started = startedAt(responseContext.attributes());
        long latency = Math.max(0L, System.currentTimeMillis() - started);
        AgentModelSource source = ctx.currentSource();
        ChatModelRequest req = responseContext.request();
        ChatModelResponse resp = responseContext.response();
        String model = resp != null && resp.model() != null
                ? resp.model()
                : (req == null ? null : req.model());
        Integer in = null;
        Integer out = null;
        String finish = null;
        if (resp != null) {
            if (resp.tokenUsage() != null) {
                in = resp.tokenUsage().inputTokenCount();
                out = resp.tokenUsage().outputTokenCount();
            }
            if (resp.finishReason() != null) {
                finish = resp.finishReason().name();
            }
        }
        ctx.recordModelResponse(source, model, latency, in, out, finish);
    }

    @Override
    public void onError(ChatModelErrorContext errorContext) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null || ctx.isClosed() || errorContext == null) {
            return;
        }
        long started = startedAt(errorContext.attributes());
        long latency = Math.max(0L, System.currentTimeMillis() - started);
        AgentModelSource source = ctx.currentSource();
        ChatModelRequest req = errorContext.request();
        String model = req == null ? null : req.model();
        String ex = errorContext.error() == null ? null : errorContext.error().getClass().getSimpleName();
        ctx.recordModelError(source, model, latency, ex);
    }

    private static long startedAt(java.util.Map<Object, Object> attributes) {
        if (attributes == null) {
            return System.currentTimeMillis();
        }
        Object v = attributes.get(ATTR_STARTED);
        return v instanceof Long l ? l : System.currentTimeMillis();
    }
}
