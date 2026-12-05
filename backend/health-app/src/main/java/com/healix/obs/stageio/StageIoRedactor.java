package com.healix.obs.stageio;

import com.healix.agent.observation.stageio.IoCaptureLevel;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Stage I/O 载荷脱敏。
 *
 * <p><b>不得</b>复用 {@code AgentErrors.sanitizeLogMessage}：该函数会把长业务正文（envelope/prompt）
 * 判为不安全并清空，导致 Ops 看不到真实 I/O。
 */
public final class StageIoRedactor {

    private static final Set<String> SECRET_KEYS = Set.of(
            "apikey", "api_key", "authorization", "password", "secret", "token", "accessToken", "refreshToken");

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_JSON_CHARS = 96_000;
    private static final int REDACTED_STRING_MAX = 24_000;
    private static final int FULL_STRING_MAX = 64_000;
    private static final Pattern PHONE = Pattern.compile("(?<!\\d)(1[3-9]\\d{9})(?!\\d)");
    private static final Pattern ID_CARD = Pattern.compile("(?<!\\d)(\\d{17}[\\dXx])(?!\\d)");

    private StageIoRedactor() {}

    public static String toJson(Object payload, IoCaptureLevel level) {
        if (payload == null) {
            return null;
        }
        try {
            Object scrubbed = scrub(payload, level == null ? IoCaptureLevel.OFF : level, 0);
            String json = MAPPER.writeValueAsString(scrubbed);
            if (json != null && json.length() > MAX_JSON_CHARS) {
                return json.substring(0, MAX_JSON_CHARS) + "…/*truncated*/";
            }
            return json;
        } catch (Exception ex) {
            return "{\"captureStatus\":\"CAPTURE_FAILED\",\"reason\":\"SERIALIZE\"}";
        }
    }

    public static String summarize(Object payload, int max) {
        if (payload == null) {
            return null;
        }
        String s = maskPii(String.valueOf(payload));
        if (s.length() > max) {
            return s.substring(0, max);
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static Object scrub(Object value, IoCaptureLevel level, int depth) {
        if (value == null || depth > 14) {
            return value;
        }
        if (value instanceof Map<?, ?> map) {
            ObjectNode node = MAPPER.createObjectNode();
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                String key = String.valueOf(e.getKey());
                if (isSecret(key)) {
                    node.put(key, "***");
                    continue;
                }
                Object child = scrub(e.getValue(), level, depth + 1);
                if (child == null) {
                    node.putNull(key);
                } else if (child instanceof String s) {
                    node.put(key, s);
                } else if (child instanceof Number n) {
                    node.putPOJO(key, n);
                } else if (child instanceof Boolean b) {
                    node.put(key, b);
                } else {
                    node.set(key, MAPPER.valueToTree(child));
                }
            }
            return MAPPER.convertValue(node, Map.class);
        }
        if (value instanceof Iterable<?> it) {
            ArrayNode arr = MAPPER.createArrayNode();
            for (Object o : it) {
                arr.add(MAPPER.valueToTree(scrub(o, level, depth + 1)));
            }
            return MAPPER.convertValue(arr, Object.class);
        }
        if (value instanceof String s) {
            return limitString(maskPii(s), level);
        }
        return value;
    }

    private static String limitString(String s, IoCaptureLevel level) {
        if (s == null) {
            return null;
        }
        int max = level == IoCaptureLevel.FULL_DETAIL ? FULL_STRING_MAX : REDACTED_STRING_MAX;
        if (level == IoCaptureLevel.METADATA) {
            max = 256;
        }
        if (s.length() <= max) {
            return s;
        }
        return s.substring(0, max) + "…/*truncated*/";
    }

    private static String maskPii(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String s = PHONE.matcher(raw).replaceAll(m -> {
            String g = m.group(1);
            return g.substring(0, 3) + "****" + g.substring(7);
        });
        return ID_CARD.matcher(s).replaceAll(m -> {
            String g = m.group(1);
            return g.substring(0, 4) + "**********" + g.substring(14);
        });
    }

    private static boolean isSecret(String key) {
        String k = key.toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        for (String s : SECRET_KEYS) {
            if (k.contains(s.toLowerCase(Locale.ROOT).replace("_", ""))) {
                return true;
            }
        }
        return false;
    }
}
