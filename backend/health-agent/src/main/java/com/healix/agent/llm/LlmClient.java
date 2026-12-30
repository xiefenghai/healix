package com.healix.agent.llm;

import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentModelSource;
import com.healix.common.exception.BusinessException;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.StreamingResponseHandler;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.chat.StreamingChatLanguageModel;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.output.TokenUsage;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * LLM 门面：文本 chat/stream 走 langchain4j；关闭思考的文本调用与识图走 DeepSeek HTTP。
 */
@Slf4j
@Service
public class LlmClient {

    private final ChatLanguageModel chatModel;
    private final StreamingChatLanguageModel streamingChatModel;
    private final DeepSeekChatCompletionsClient deepSeekChatCompletionsClient;

    public LlmClient(
            @Autowired(required = false) @Qualifier("healixChatModel") ChatLanguageModel chatModel,
            @Autowired(required = false) @Qualifier("healixStreamingChatModel")
                    StreamingChatLanguageModel streamingChatModel,
            @Autowired(required = false) DeepSeekChatCompletionsClient deepSeekChatCompletionsClient) {
        this.chatModel = chatModel;
        this.streamingChatModel = streamingChatModel;
        this.deepSeekChatCompletionsClient = deepSeekChatCompletionsClient;
    }

    private NonThinkingChatClient nonThinkingClient;

    @Autowired(required = false)
    void setNonThinkingClient(NonThinkingChatClient nonThinkingClient) {
        this.nonThinkingClient = nonThinkingClient;
    }

    @Value("${healix.agent.enabled:false}")
    private boolean enabled;

    @Value("${healix.agent.provider:deepseek}")
    private String provider;

    @Value("${healix.agent.models.chat:deepseek-flash}")
    private String chatModelName;

    @Value("${healix.agent.vision.model:}")
    private String visionModelName;

    /**
     * 为 true 时额外打印请求/响应<strong>元数据</strong>（字符数等）。
     * 与 {@link #logPayload} 独立：本开关仍不写 Prompt / 回复原文（A6）。
     */
    @Value("${healix.agent.llm.log-request:false}")
    private boolean logRequest;

    /**
     * 为 true 时打印完整 system/user/history 与模型回复原文（仅本地联调）。
     * 生产默认 false；开启会在日志中留下健康数据与 Prompt。
     */
    @Value("${healix.agent.llm.log-payload:false}")
    private boolean logPayload;

    /** 单条明文日志上限，避免超长 Prompt 撑爆控制台。 */
    private static final int PAYLOAD_LOG_MAX_CHARS = 20000;

    public boolean isEnabled() {
        return enabled && chatModel != null;
    }

    public boolean isVisionEnabled() {
        return enabled && deepSeekChatCompletionsClient != null;
    }

    public LlmResponse chat(String systemPrompt, String userMessage, List<ChatTurn> history) {
        return chat("chat", systemPrompt, userMessage, history);
    }

    public LlmResponse chat(String scene, String systemPrompt, String userMessage, List<ChatTurn> history) {
        if (!enabled || chatModel == null) {
            log.debug("[LLM] skipped scene={} reason={}", scene, enabled ? "no_model" : "disabled");
            return LlmResponse.disabled();
        }
        long started = System.currentTimeMillis();
        int historySize = history == null ? 0 : history.size();
        log.info(
                "[LLM] start scene={} mode=chat provider={} model={} systemChars={} userChars={} historyTurns={}",
                scene,
                provider,
                chatModelName,
                length(systemPrompt),
                length(userMessage),
                historySize);
        logRequestPayload(scene, "chat", systemPrompt, userMessage, history);
        AgentModelSource source = beginHarnessModel(chatModelName);
        try {
            List<ChatMessage> messages = buildMessages(systemPrompt, userMessage, history);
            logLlmRequestMeta(chatModelName, messages);
            Response<AiMessage> response = chatModel.generate(messages);
            LlmResponse result = toResponse(response);
            logLlmReturnMeta(chatModelName, result);
            logSuccess(scene, "chat", started, result);
            endHarnessModel(source, chatModelName, started, result, null);
            return result;
        } catch (Exception e) {
            logFailure(scene, "chat", started, e);
            endHarnessModel(source, chatModelName, started, null, e);
            return LlmResponse.disabled();
        }
    }

    /** 关闭思考模式的单轮调用，响应更快；不可用时回落普通 chat。 */
    public LlmResponse chatWithoutThinking(String scene, String systemPrompt, String userMessage) {
        if (!isEnabled() || nonThinkingClient == null) {
            return chat(scene, systemPrompt, userMessage, List.of());
        }
        String mode = "chat-no-thinking";
        long started = System.currentTimeMillis();
        log.info(
                "[LLM] start scene={} mode={} provider={} model={} systemChars={} userChars={}",
                scene,
                mode,
                provider,
                chatModelName,
                length(systemPrompt),
                length(userMessage));
        logRequestPayload(scene, mode, systemPrompt, userMessage, List.of());
        AgentModelSource source = beginHarnessModel(chatModelName);
        try {
            LlmResponse result = nonThinkingClient.chat(systemPrompt, userMessage);
            logLlmReturnMeta(chatModelName, result);
            logSuccess(scene, mode, started, result);
            endHarnessModel(source, chatModelName, started, result, null);
            return result;
        } catch (Exception e) {
            logFailure(scene, mode, started, e);
            endHarnessModel(source, chatModelName, started, null, e);
            return LlmResponse.disabled();
        }
    }

    public LlmResponse streamChat(
            String systemPrompt, String userMessage, List<ChatTurn> history, Consumer<String> onToken) {
        return streamChat("stream", systemPrompt, userMessage, history, onToken);
    }

    public LlmResponse streamChat(
            String scene,
            String systemPrompt,
            String userMessage,
            List<ChatTurn> history,
            Consumer<String> onToken) {
        if (!enabled || streamingChatModel == null) {
            // 无流式 bean 时回落同步 chat，再一次性回调
            if (enabled && chatModel != null) {
                LlmResponse once = chat(scene, systemPrompt, userMessage, history);
                if (once.fromLlm() && StringUtils.hasText(once.content()) && onToken != null) {
                    onToken.accept(once.content());
                }
                return once;
            }
            log.debug("[LLM] skipped scene={} reason={}", scene, enabled ? "no_stream_model" : "disabled");
            return LlmResponse.disabled();
        }
        long started = System.currentTimeMillis();
        int historySize = history == null ? 0 : history.size();
        log.info(
                "[LLM] start scene={} mode=stream provider={} model={} systemChars={} userChars={} historyTurns={}",
                scene,
                provider,
                chatModelName,
                length(systemPrompt),
                length(userMessage),
                historySize);
        logRequestPayload(scene, "stream", systemPrompt, userMessage, history);
        StringBuilder full = new StringBuilder();
        AtomicReference<TokenUsage> usageRef = new AtomicReference<>();
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        AgentModelSource source = beginHarnessModel(chatModelName);
        try {
            List<ChatMessage> messages = buildMessages(systemPrompt, userMessage, history);
            logLlmRequestMeta(chatModelName, messages);
            streamingChatModel.generate(
                    messages,
                    new StreamingResponseHandler<>() {
                        @Override
                        public void onNext(String token) {
                            if (StringUtils.hasText(token)) {
                                full.append(token);
                                if (onToken != null) {
                                    onToken.accept(token);
                                }
                            }
                        }

                        @Override
                        public void onComplete(Response<AiMessage> response) {
                            if (response != null) {
                                usageRef.set(response.tokenUsage());
                                if (full.isEmpty()
                                        && response.content() != null
                                        && StringUtils.hasText(response.content().text())) {
                                    full.append(response.content().text());
                                }
                            }
                            done.countDown();
                        }

                        @Override
                        public void onError(Throwable error) {
                            errorRef.set(error);
                            done.countDown();
                        }
                    });
            if (!done.await(180, TimeUnit.SECONDS)) {
                throw new IllegalStateException("LLM stream timeout");
            }
            if (errorRef.get() != null) {
                throw new IllegalStateException(errorRef.get().getMessage(), errorRef.get());
            }
            TokenUsage usage = usageRef.get();
            LlmResponse result = new LlmResponse(
                    full.isEmpty() ? null : full.toString(),
                    !full.isEmpty(),
                    usage == null ? null : usage.inputTokenCount(),
                    usage == null ? null : usage.outputTokenCount());
            if (!result.fromLlm() || !StringUtils.hasText(result.content())) {
                logLlmReturnMeta(chatModelName, result);
                log.warn(
                        "[LLM] empty scene={} mode=stream provider={} model={} elapsedMs={}",
                        scene,
                        provider,
                        chatModelName,
                        System.currentTimeMillis() - started);
                endHarnessModel(source, chatModelName, started, result, null);
                return LlmResponse.disabled();
            }
            logLlmReturnMeta(chatModelName, result);
            logSuccess(scene, "stream", started, result);
            endHarnessModel(source, chatModelName, started, result, null);
            return result;
        } catch (Exception e) {
            logFailure(scene, "stream", started, e);
            endHarnessModel(source, chatModelName, started, null, e);
            return LlmResponse.disabled();
        }
    }

    private List<ChatMessage> buildMessages(String systemPrompt, String userMessage, List<ChatTurn> history) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(SystemMessage.from(systemPrompt == null ? "" : systemPrompt));
        if (history != null) {
            for (ChatTurn turn : history) {
                if (StringUtils.hasText(turn.user())) {
                    messages.add(UserMessage.from(turn.user()));
                }
                if (StringUtils.hasText(turn.assistant())) {
                    messages.add(AiMessage.from(turn.assistant()));
                }
            }
        }
        messages.add(UserMessage.from(userMessage == null ? "" : userMessage));
        return messages;
    }

    private static LlmResponse toResponse(Response<AiMessage> response) {
        String content =
                response == null || response.content() == null ? null : response.content().text();
        Integer promptTokens = null;
        Integer completionTokens = null;
        if (response != null && response.tokenUsage() != null) {
            promptTokens = response.tokenUsage().inputTokenCount();
            completionTokens = response.tokenUsage().outputTokenCount();
        }
        return new LlmResponse(content, StringUtils.hasText(content), promptTokens, completionTokens);
    }

    public LlmResponse chatWithImage(
            String systemPrompt, String userMessage, String imageBase64, String mimeType) {
        return chatWithImage("vision", systemPrompt, userMessage, imageBase64, mimeType);
    }

    public LlmResponse chatWithImage(
            String scene, String systemPrompt, String userMessage, String imageBase64, String mimeType) {
        return chatWithImages(scene, systemPrompt, userMessage, List.of(new VisionImage(imageBase64, mimeType)));
    }

    /** 多张图放在同一条用户消息里，模型一次看全（如同一餐的多角度照片）。 */
    public LlmResponse chatWithImages(
            String scene, String systemPrompt, String userMessage, List<VisionImage> images) {
        if (!enabled) {
            log.debug("[LLM] skipped scene={} reason=disabled", scene);
            return LlmResponse.disabled();
        }
        if (images == null || images.isEmpty() || images.stream().anyMatch(i -> !StringUtils.hasText(i.base64()))) {
            log.debug("[LLM] skipped scene={} reason=empty_image", scene);
            return LlmResponse.disabled();
        }
        if (deepSeekChatCompletionsClient == null) {
            throw new BusinessException(
                    "检验单 OCR 需要识图模型。请配置 healix.agent.vision"
                            + "（默认 deepseek-flash，复用 DEEPSEEK_API_KEY / healix.agent.api-key）");
        }
        String modelLabel = StringUtils.hasText(visionModelName) ? visionModelName : chatModelName;
        long started = System.currentTimeMillis();
        log.info(
                "[LLM] start scene={} mode=vision provider={} model={} systemChars={} userChars={} images={} imageBytes={}",
                scene,
                provider,
                modelLabel,
                length(systemPrompt),
                length(userMessage),
                images.size(),
                images.stream().mapToInt(i -> i.base64().length()).sum());
        logRequestPayload(scene, "vision", systemPrompt, userMessage, List.of());
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            ctx.recordModelRequest(AgentModelSource.TOOL_LLM_VISION, modelLabel, null);
        }
        try {
            List<String> dataUrls = images.stream()
                    .map(i -> toImageDataUrl(i.base64(), i.mimeType()))
                    .toList();
            var ds = deepSeekChatCompletionsClient.chatWithImages(scene, systemPrompt, userMessage, dataUrls);
            LlmResponse result =
                    new LlmResponse(ds.content(), ds.hasContent(), ds.promptTokens(), ds.completionTokens());
            if (!StringUtils.hasText(result.content())) {
                log.warn(
                        "[LLM] empty-content scene={} mode=vision provider={} model={} finishReason={}",
                        scene,
                        provider,
                        modelLabel,
                        ds.finishReason());
            }
            logSuccess(scene, "vision", started, result, modelLabel);
            if (ctx != null) {
                ctx.recordVisionRequest(scene, System.currentTimeMillis() - started, result.fromLlm());
            }
            return result;
        } catch (BusinessException e) {
            if (ctx != null) {
                ctx.recordVisionRequest(scene, System.currentTimeMillis() - started, false);
                ctx.recordModelError(
                        AgentModelSource.TOOL_LLM_VISION, modelLabel, System.currentTimeMillis() - started, e.getClass().getName());
            }
            throw e;
        } catch (Exception e) {
            logFailure(scene, "vision", started, e, modelLabel);
            if (ctx != null) {
                ctx.recordVisionRequest(scene, System.currentTimeMillis() - started, false);
                ctx.recordModelError(
                        AgentModelSource.TOOL_LLM_VISION, modelLabel, System.currentTimeMillis() - started, e.getClass().getName());
            }
            throw toVisionBusinessException(e);
        }
    }

    private static String toImageDataUrl(String imageBase64, String mimeType) {
        String mime = StringUtils.hasText(mimeType) ? mimeType.trim() : "image/jpeg";
        if (imageBase64.startsWith("data:")) {
            return imageBase64;
        }
        return "data:" + mime + ";base64," + stripDataUrl(imageBase64);
    }

    private BusinessException toVisionBusinessException(Exception e) {
        // A6：固定提示；原文只走受控诊断日志，不进入卡片
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("exceptionClass", e == null ? "" : e.getClass().getSimpleName());
        fields.put("errorMessage", com.healix.agent.harness.AgentErrors.sanitizeLogMessage(
                e == null ? null : e.getMessage()));
        com.healix.agent.harness.AgentExecutionLog.diag("VISION_LLM_FAILED", fields, e);
        String message = e == null || e.getMessage() == null ? "" : e.getMessage();
        if (message.contains("does not support image") || message.contains("image")) {
            return new BusinessException("当前识图暂时不可用，请稍后重试或更换识图模型配置。");
        }
        return new BusinessException("检验单识图暂时失败，请稍后重试。");
    }

    /** 普通日志仅元数据；禁止写入 Prompt 原文。 */
    private static void logLlmRequestMeta(String model, List<ChatMessage> messages) {
        int chars = 0;
        int turns = messages == null ? 0 : messages.size();
        if (messages != null) {
            for (ChatMessage msg : messages) {
                if (msg instanceof SystemMessage sm) {
                    chars += length(sm.text());
                } else if (msg instanceof UserMessage um) {
                    chars += length(um.singleText());
                } else if (msg instanceof AiMessage am) {
                    chars += length(am.text());
                }
            }
        }
        log.info("[LLM] request-meta model={} messageTurns={} inputChars={}", model, turns, chars);
    }

    /** 普通日志仅元数据；禁止写入模型回复原文。 */
    private static void logLlmReturnMeta(String model, LlmResponse result) {
        log.info(
                "[LLM] response-meta model={} responseChars={} promptTokens={} completionTokens={} fromLlm={}",
                model,
                result == null ? 0 : length(result.content()),
                result == null ? null : result.promptTokens(),
                result == null ? null : result.completionTokens(),
                result != null && result.fromLlm());
    }

    /**
     * log-payload=true：打印完整请求原文；否则 log-request=true 仅元数据且抑制原文。
     */
    private void logRequestPayload(
            String scene, String mode, String systemPrompt, String userMessage, List<ChatTurn> history) {
        if (logPayload) {
            log.info(
                    "[LLM] request-payload scene={} mode={} system=\n{}\n--- user=\n{}\n--- historyTurns={} history=\n{}",
                    scene,
                    mode,
                    clipPayload(systemPrompt),
                    clipPayload(userMessage),
                    history == null ? 0 : history.size(),
                    clipPayload(formatHistory(history)));
            return;
        }
        if (!logRequest) {
            return;
        }
        log.info(
                "[LLM] request-meta scene={} mode={} systemChars={} userChars={} historyTurns={} note=raw_payload_suppressed",
                scene,
                mode,
                length(systemPrompt),
                length(userMessage),
                history == null ? 0 : history.size());
    }

    private void logResponsePayload(String scene, String mode, LlmResponse result) {
        if (result == null) {
            return;
        }
        if (logPayload) {
            log.info(
                    "[LLM] response-payload scene={} mode={} fromLlm={} content=\n{}",
                    scene,
                    mode,
                    result.fromLlm(),
                    clipPayload(result.content()));
            return;
        }
        if (!logRequest) {
            return;
        }
        log.info(
                "[LLM] response-meta scene={} mode={} responseChars={} note=raw_payload_suppressed",
                scene,
                mode,
                length(result.content()));
    }

    private static String formatHistory(List<ChatTurn> history) {
        if (history == null || history.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < history.size(); i++) {
            ChatTurn t = history.get(i);
            if (t == null) {
                continue;
            }
            sb.append('[').append(i).append("] user=").append(nullToEmpty(t.user())).append('\n');
            sb.append('[').append(i).append("] assistant=").append(nullToEmpty(t.assistant())).append('\n');
        }
        return sb.toString();
    }

    private static String clipPayload(String raw) {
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

    private void logSuccess(String scene, String mode, long startedMs, LlmResponse result) {
        logSuccess(scene, mode, startedMs, result, chatModelName);
    }

    private void logSuccess(String scene, String mode, long startedMs, LlmResponse result, String model) {
        log.info(
                "[LLM] success scene={} mode={} provider={} model={} elapsedMs={} responseChars={} promptTokens={} completionTokens={}",
                scene,
                mode,
                provider,
                model,
                System.currentTimeMillis() - startedMs,
                length(result.content()),
                result.promptTokens(),
                result.completionTokens());
        logResponsePayload(scene, mode, result);
    }

    private void logFailure(String scene, String mode, long startedMs, Exception e) {
        logFailure(scene, mode, startedMs, e, chatModelName);
    }

    private void logFailure(String scene, String mode, long startedMs, Exception e, String model) {
        Throwable root = e == null ? null : AgentErrors.unwrap(e);
        String safeMessage = root == null ? "" : AgentErrors.sanitizeLogMessage(root.getMessage());
        String exceptionClass = root == null ? "" : root.getClass().getSimpleName();
        log.warn(
                "[LLM] failed scene={} mode={} provider={} model={} elapsedMs={} exceptionClass={} errorMessage={} causeChain={}",
                scene,
                mode,
                provider,
                model,
                System.currentTimeMillis() - startedMs,
                exceptionClass,
                safeMessage,
                e == null ? "" : AgentErrors.sanitizeCauseChain(e));
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("scene", scene);
        fields.put("mode", mode);
        fields.put("model", model == null ? "" : model);
        fields.put("exceptionClass", exceptionClass);
        if (StringUtils.hasText(safeMessage)) {
            fields.put("errorMessage", safeMessage);
        }
        AgentExecutionLog.diag("LLM_FAILED", fields, e);
    }

    private static int length(String text) {
        return text == null ? 0 : text.length();
    }

    private static String stripDataUrl(String base64) {
        int comma = base64.indexOf(',');
        return comma >= 0 ? base64.substring(comma + 1) : base64;
    }

    /**
     * A1：有执行上下文时，将 LlmClient 调用记为工具内 LLM（非 Planner；Planner 走 AiServices）。
     * A3 起由执行器压入工具帧后，以栈顶为准。
     */
    private static AgentModelSource beginHarnessModel(String model) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null) {
            return AgentModelSource.GENERAL_LLM;
        }
        AgentModelSource source = ctx.currentSource();
        if (source == AgentModelSource.GENERAL_LLM) {
            source = AgentModelSource.TOOL_LLM_TEXT;
        }
        if (source == AgentModelSource.TOOL_LLM_TEXT) {
            ctx.noteNestedTextLlm();
        } else if (source == AgentModelSource.TOOL_LLM_VISION) {
            ctx.noteVisionLlm();
        } else if (source == AgentModelSource.AGENT_PLANNER) {
            // 不应经 LlmClient；若误入则只记日志不计入 plannerRequests
            source = AgentModelSource.TOOL_LLM_TEXT;
            ctx.noteNestedTextLlm();
        }
        ctx.recordModelRequest(source, model, null);
        return source;
    }

    private static void endHarnessModel(
            AgentModelSource source, String model, long startedMs, LlmResponse result, Exception error) {
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx == null || source == AgentModelSource.GENERAL_LLM) {
            return;
        }
        long latency = System.currentTimeMillis() - startedMs;
        if (error != null) {
            ctx.recordModelError(source, model, latency, error.getClass().getName());
            return;
        }
        ctx.recordModelResponse(
                source,
                model,
                latency,
                result == null ? null : result.promptTokens(),
                result == null ? null : result.completionTokens(),
                null);
    }

    public record ChatTurn(String user, String assistant) {}

    public record VisionImage(String base64, String mimeType) {}
}
