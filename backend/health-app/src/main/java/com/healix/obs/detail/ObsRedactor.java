package com.healix.obs.detail;

import com.healix.agent.harness.AgentErrors;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 明细写入前脱敏与白名单。复用已有 {@link AgentErrors#sanitizeLogMessage}，不改 Harness。
 */
public final class ObsRedactor {

    private static final Set<String> SPAN_ATTR_WHITELIST = Set.of(
            "via", "effect", "round", "source", "model", "intentKind", "safetyAction", "a6Kind");

    private static final Set<String> EVENT_CATEGORIES = Set.of(
            "SECURITY_BLOCK", "PERMISSION_DENY", "BUSINESS_DEGRADE", "TECHNICAL");

    private static final Set<String> FORBIDDEN_ATTR_KEYS = Set.of(
            "prompt", "messages", "reasoning", "argumentsRaw", "healthFacts", "apiKey", "authorization");

    private ObsRedactor() {
    }

    public static String sanitizeMessage(String raw) {
        if (raw == null) {
            return null;
        }
        String safe = AgentErrors.sanitizeLogMessage(raw);
        if (safe != null && safe.length() > 512) {
            return safe.substring(0, 512);
        }
        return safe;
    }

    public static String sanitizeStackSummary(String raw) {
        String safe = sanitizeMessage(raw);
        if (safe == null) {
            return null;
        }
        if (safe.length() > 2000) {
            return safe.substring(0, 2000);
        }
        return safe;
    }

    /** 只保留白名单键；遇到禁止键直接丢弃该键。 */
    public static Map<String, String> filterSpanAttributes(Map<String, String> raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : raw.entrySet()) {
            if (e.getKey() == null) {
                continue;
            }
            String key = e.getKey();
            if (FORBIDDEN_ATTR_KEYS.contains(key) || FORBIDDEN_ATTR_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (SPAN_ATTR_WHITELIST.contains(key)) {
                out.put(key, e.getValue());
            }
        }
        return Map.copyOf(out);
    }

    public static boolean allowedEventCategory(String category) {
        return category != null && EVENT_CATEGORIES.contains(category);
    }
}
