package com.healix.agent.assistant.planning;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * 将模型 JSON 解析为 {@link HealthUnderstanding}。非法枚举 / 缺字段 / 无法解析 → UNKNOWN（不回退关键词）。
 */
public final class HealthUnderstandingParser {

    private HealthUnderstandingParser() {}

    public static HealthUnderstanding parse(String content) {
        if (!StringUtils.hasText(content)) {
            return HealthUnderstanding.unknown(true, "empty_model_content");
        }
        try {
            JsonNode root = readJson(content);
            if (root == null || !root.isObject()) {
                return HealthUnderstanding.unknown(true, "non_object_json");
            }
            HealthIntentKind kind = enumOrNull(root.get("intentKind"), HealthIntentKind.class);
            if (kind == null) {
                return HealthUnderstanding.unknown(true, "invalid_intentKind");
            }
            List<HealthTopic> topics = parseEnumArray(root.get("topics"), HealthTopic.class);
            List<HealthFacet> facets = parseEnumArray(root.get("facets"), HealthFacet.class);
            if (topics == null || facets == null) {
                return HealthUnderstanding.unknown(true, "invalid_enum_array");
            }
            if (!root.has("timeRange") || root.get("timeRange").isNull()) {
                return HealthUnderstanding.unknown(true, "missing_timeRange");
            }
            HealthTimeRange timeRange = enumOrNull(root.get("timeRange"), HealthTimeRange.class);
            if (timeRange == null) {
                return HealthUnderstanding.unknown(true, "invalid_timeRange");
            }
            if (!root.has("clarificationRequired") || !root.get("clarificationRequired").isBoolean()) {
                return HealthUnderstanding.unknown(true, "invalid_clarificationRequired");
            }
            boolean clarification = root.get("clarificationRequired").asBoolean();
            String reason = root.has("clarificationReason") && root.get("clarificationReason").isTextual()
                    ? root.get("clarificationReason").asText("")
                    : "";
            // 禁止模型自由字符串；已由 enum 解析保证。忽略历史 answerRequirements 字段。
            if (kind == HealthIntentKind.UNKNOWN) {
                return new HealthUnderstanding(kind, topics, facets, timeRange, true, reason);
            }
            return new HealthUnderstanding(kind, topics, facets, timeRange, clarification, reason);
        } catch (Exception ex) {
            return HealthUnderstanding.unknown(true, "parse_exception");
        }
    }

    private static JsonNode readJson(String content) throws Exception {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            int start = trimmed.indexOf('{');
            int end = trimmed.lastIndexOf('}');
            if (start >= 0 && end > start) {
                trimmed = trimmed.substring(start, end + 1);
            }
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            trimmed = trimmed.substring(start, end + 1);
        }
        return JsonUtils.mapper().readTree(trimmed);
    }

    private static <E extends Enum<E>> E enumOrNull(JsonNode node, Class<E> type) {
        if (node == null || !node.isTextual()) {
            return null;
        }
        String raw = node.asText("").trim().toUpperCase(Locale.ROOT);
        if (raw.isEmpty()) {
            return null;
        }
        try {
            return Enum.valueOf(type, raw);
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** null 节点视为空数组；任一非法元素 → 返回 null 表示失败。 */
    private static <E extends Enum<E>> List<E> parseEnumArray(JsonNode node, Class<E> type) {
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            return null;
        }
        Set<E> out = new LinkedHashSet<>();
        for (JsonNode item : node) {
            E v = enumOrNull(item, type);
            if (v == null) {
                return null;
            }
            out.add(v);
        }
        return new ArrayList<>(out);
    }
}
