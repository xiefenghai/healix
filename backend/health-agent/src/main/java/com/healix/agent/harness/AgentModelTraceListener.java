package com.healix.agent.harness;

import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelRequest;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponse;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 模型请求/响应/错误观测。按 {@link AgentExecutionContext#currentSource()} 区分 PLANNER / TOOL_LLM_*。
 *
 * <p>{@code healix.agent.llm.log-payload=true} 时额外打印 ReAct/Planner 完整 messages 与模型回复原文
 * （Understanding 等走 {@code LlmClient} 的 payload 日志）。
 */
@Component
public class AgentModelTraceListener implements ChatModelListener {

    private static final Logger log = LoggerFactory.getLogger(AgentModelTraceListener.class);

    private static final Object ATTR_STARTED = new Object();

    private static final int PAYLOAD_LOG_MAX_CHARS = 20000;

    @Value("${healix.agent.llm.log-payload:false}")
    private boolean logPayload;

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
        if (logPayload && req != null) {
            log.info(
                    "[LLM] planner-request-payload source={} model={} toolSpecCount={} messages=\n{}",
                    source,
                    model,
                    toolSpecCount,
                    clip(formatMessages(req.messages())));
        }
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
        if (logPayload && resp != null) {
            log.info(
                    "[LLM] planner-response-payload source={} model={} finishReason={} content=\n{}",
                    source,
                    model,
                    finish,
                    clip(formatAiMessage(resp.aiMessage())));
        }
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

    private static String formatMessages(List<ChatMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < messages.size(); i++) {
            ChatMessage msg = messages.get(i);
            sb.append('[').append(i).append("] ").append(formatOne(msg)).append('\n');
        }
        return sb.toString();
    }

    private static String formatOne(ChatMessage msg) {
        if (msg == null) {
            return "null";
        }
        if (msg instanceof SystemMessage sm) {
            return "SYSTEM: " + nullToEmpty(sm.text());
        }
        if (msg instanceof UserMessage um) {
            return "USER: " + nullToEmpty(um.singleText());
        }
        if (msg instanceof AiMessage am) {
            return "AI: " + formatAiMessage(am);
        }
        if (msg instanceof ToolExecutionResultMessage tr) {
            return "TOOL_RESULT id="
                    + nullToEmpty(tr.id())
                    + " tool="
                    + nullToEmpty(tr.toolName())
                    + " text="
                    + nullToEmpty(tr.text());
        }
        return msg.type() + ": " + msg;
    }

    private static String formatAiMessage(AiMessage am) {
        if (am == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (am.text() != null && !am.text().isBlank()) {
            sb.append(am.text());
        }
        if (am.hasToolExecutionRequests()) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append("toolCalls=");
            List<ToolExecutionRequest> reqs = am.toolExecutionRequests();
            for (int i = 0; i < reqs.size(); i++) {
                ToolExecutionRequest r = reqs.get(i);
                if (i > 0) {
                    sb.append("; ");
                }
                sb.append(r == null ? "null" : (r.name() + "(" + nullToEmpty(r.arguments()) + ")"));
            }
        }
        return sb.toString();
    }

    private static String clip(String raw) {
        if (raw == null) {
            return "";
        }
        if (raw.length() <= PAYLOAD_LOG_MAX_CHARS) {
            return raw;
        }
        return raw.substring(0, PAYLOAD_LOG_MAX_CHARS) + "…[truncated chars=" + raw.length() + "]";
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
