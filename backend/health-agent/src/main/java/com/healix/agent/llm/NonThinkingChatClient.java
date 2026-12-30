package com.healix.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.util.JsonUtils;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;

/**
 * 关闭思考模式的单轮文本调用。langchain4j 0.35 无法附加 thinking 参数，这里直连 Chat Completions。
 * 只供 {@link LlmClient} 使用。
 */
public class NonThinkingChatClient {

    private final RestClient restClient;
    private final String model;
    private final int maxTokens;
    private final double temperature;

    public NonThinkingChatClient(String apiKey, String baseUrl, String model, int maxTokens, double temperature) {
        this.model = model;
        this.maxTokens = maxTokens;
        this.temperature = temperature;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
        factory.setReadTimeout(Duration.ofSeconds(60));
        this.restClient = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .defaultHeader("Authorization", "Bearer " + apiKey)
                .build();
    }

    LlmResponse chat(String systemPrompt, String userMessage) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("temperature", temperature);
        body.put("max_tokens", maxTokens);
        body.put("thinking", Map.of("type", "disabled"));
        body.put("messages", List.of(
                Map.of("role", "system", "content", systemPrompt == null ? "" : systemPrompt),
                Map.of("role", "user", "content", userMessage == null ? "" : userMessage)));
        byte[] raw = restClient.post()
                .uri("/chat/completions")
                .contentType(MediaType.APPLICATION_JSON)
                .body(JsonUtils.toJson(body).getBytes(StandardCharsets.UTF_8))
                .retrieve()
                .body(byte[].class);
        return parse(raw == null ? "" : new String(raw, StandardCharsets.UTF_8));
    }

    static LlmResponse parse(String raw) {
        if (!StringUtils.hasText(raw)) {
            return new LlmResponse(null, false, null, null);
        }
        JsonNode root = JsonUtils.readTree(raw);
        String content = root.path("choices").path(0).path("message").path("content").asText(null);
        JsonNode usage = root.path("usage");
        return new LlmResponse(
                content,
                StringUtils.hasText(content),
                intOrNull(usage.path("prompt_tokens")),
                intOrNull(usage.path("completion_tokens")));
    }

    private static Integer intOrNull(JsonNode n) {
        return n.isNumber() ? n.asInt() : null;
    }
}
