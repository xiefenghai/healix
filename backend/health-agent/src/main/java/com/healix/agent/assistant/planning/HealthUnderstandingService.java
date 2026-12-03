package com.healix.agent.assistant.planning;

import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.llm.LlmClient;
import com.healix.agent.llm.LlmClient.ChatTurn;
import com.healix.agent.llm.LlmResponse;
import com.healix.common.util.JsonUtils;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 本轮唯一的模型驱动健康问题理解入口。失败时返回 UNKNOWN，绝不回退关键词规则。
 */
@Service
@RequiredArgsConstructor
public class HealthUnderstandingService {

    public static final String SCENE = "health-understanding";

    private final LlmClient llmClient;

    public HealthUnderstanding understand(String userMessage, String topicHint, List<ChatTurn> history) {
        if (!StringUtils.hasText(userMessage) && !StringUtils.hasText(topicHint)) {
            return HealthUnderstanding.unknown(true, "empty_input");
        }
        if (!llmClient.isEnabled()) {
            logUnderstanding("LLM_DISABLED", null);
            return HealthUnderstanding.unknown(true, "llm_disabled");
        }
        String userPayload = buildUserPayload(userMessage, topicHint);
        LlmResponse response = llmClient.chat(SCENE, HealthUnderstandingPrompt.TEXT, userPayload, history);
        if (response == null || !response.fromLlm() || !StringUtils.hasText(response.content())) {
            logUnderstanding("LLM_EMPTY_OR_DISABLED", null);
            return HealthUnderstanding.unknown(true, "llm_empty_or_failed");
        }
        HealthUnderstanding parsed = HealthUnderstandingParser.parse(response.content());
        logUnderstanding("PARSED", parsed);
        return parsed;
    }

    /** 测试 / 确定性注入：跳过模型，直接采用已解析结果（仍不做关键词推断）。 */
    public HealthUnderstanding adopt(HealthUnderstanding understanding) {
        if (understanding == null) {
            return HealthUnderstanding.unknown(true, "null_understanding");
        }
        return understanding;
    }

    private static String buildUserPayload(String userMessage, String topicHint) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userMessage", userMessage == null ? "" : userMessage);
        if (StringUtils.hasText(topicHint)) {
            payload.put("topicHint", topicHint.trim());
        }
        return JsonUtils.toJson(payload);
    }

    private static void logUnderstanding(String stage, HealthUnderstanding u) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("stage", stage);
        fields.put("promptVersion", HealthUnderstandingPrompt.VERSION);
        if (u != null) {
            fields.put("intentKind", u.intentKind().name());
            fields.put("clarificationRequired", u.clarificationRequired());
            fields.put(
                    "facets",
                    u.facets().stream().map(Enum::name).toList().toString());
            fields.put(
                    "topics",
                    u.topics().stream().map(Enum::name).toList().toString());
        }
        AgentExecutionLog.info("HEALTH_UNDERSTANDING", fields);
    }
}
