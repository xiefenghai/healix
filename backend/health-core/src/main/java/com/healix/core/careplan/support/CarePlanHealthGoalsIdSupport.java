package com.healix.core.careplan.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import com.healix.common.util.SnowflakeId;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import org.springframework.util.StringUtils;

/** goalId / taskCode 生成与归一（语义指纹复用，禁止裸雪花当长期 taskCode）。 */
public final class CarePlanHealthGoalsIdSupport {

    public static final Set<String> STABLE_TASK_CODES = Set.of(
            "WEIGHT_LOG",
            "BP_HOME",
            "GLUCOSE_CHECK",
            "SLEEP_LOG",
            "MOOD_LOG",
            "WATER_LOG",
            "DIET_LOG",
            "WALK_POST_MEAL",
            "MED_REMINDER",
            "SEDENTARY_BREAK");

    private CarePlanHealthGoalsIdSupport() {}

    public static String newGoalId() {
        return SnowflakeId.nextCode("G", 20);
    }

    /** 派生只读 V8 视图用 id，不写回已发布库。 */
    public static String derivedV8GoalId(String versionOrDraftId, String metric) {
        String v = StringUtils.hasText(versionOrDraftId) ? versionOrDraftId : "x";
        String m = StringUtils.hasText(metric) ? metric.trim().toUpperCase(Locale.ROOT) : "UNK";
        return "v8-" + v + "-" + m;
    }

    public static String goalMatchKey(JsonNode item) {
        if (item == null || !item.isObject()) {
            return null;
        }
        String goalType = upper(text(item, "goalType"), "OUTCOME");
        String category = upper(text(item, "goalCategory"), upper(text(item, "metric"), null));
        if (!StringUtils.hasText(category)) {
            return null;
        }
        if ("BLOOD_GLUCOSE".equals(category) || "FPG".equals(category)) {
            String slot = upper(item.path("metricSpec").path("glucoseSlot").asText(null), "FASTING");
            if ("FPG".equals(category)) {
                category = "BLOOD_GLUCOSE";
            }
            return goalType + "|" + category + "|" + slot;
        }
        if ("BEHAVIOR".equals(goalType)) {
            String behavior = upper(item.path("behaviorSpec").path("behaviorType").asText(null), "OTHER");
            return goalType + "|" + category + "|" + behavior;
        }
        return goalType + "|" + category;
    }

    public static String taskMatchKey(String category, String behaviorType, String relatedRef, String frequency, String title) {
        return String.join(
                "|",
                upper(category, ""),
                upper(behaviorType, ""),
                upper(relatedRef, ""),
                upper(frequency, "QD"),
                normalizeTitleToken(title));
    }

    public static String resolveTaskCode(
            String codeHint,
            String category,
            String behaviorType,
            String relatedRef,
            String frequency,
            String title,
            ObjectNode registry) {
        String hint = upper(codeHint, null);
        if (hint != null && STABLE_TASK_CODES.contains(hint)) {
            remember(registry, taskMatchKey(category, behaviorType, relatedRef, frequency, title), hint);
            return hint;
        }
        String fromRelated = mapRelatedRef(relatedRef, category);
        if (fromRelated != null) {
            remember(registry, taskMatchKey(category, behaviorType, relatedRef, frequency, title), fromRelated);
            return fromRelated;
        }
        String fromBehavior = mapBehavior(behaviorType, category);
        if (fromBehavior != null) {
            remember(registry, taskMatchKey(category, behaviorType, relatedRef, frequency, title), fromBehavior);
            return fromBehavior;
        }
        String matchKey = taskMatchKey(category, behaviorType, relatedRef, frequency, title);
        if (registry != null && registry.hasNonNull(matchKey)) {
            return registry.path(matchKey).asText();
        }
        String custom = "CUS_" + fingerprint(matchKey);
        remember(registry, matchKey, custom);
        return custom;
    }

    public static ObjectNode registryFromSnapshot(JsonNode snapshot) {
        if (snapshot != null && snapshot.isObject() && snapshot.path("taskCodeRegistry").isObject()) {
            return (ObjectNode) snapshot.path("taskCodeRegistry").deepCopy();
        }
        return JsonUtils.emptyObject();
    }

    public static void putRegistry(ObjectNode snapshot, ObjectNode registry) {
        if (snapshot != null && registry != null) {
            snapshot.set("taskCodeRegistry", registry);
        }
    }

    private static String mapRelatedRef(String relatedRef, String category) {
        String ref = upper(relatedRef, null);
        if (ref == null) {
            return null;
        }
        return switch (ref) {
            case "WEIGHT" -> "WEIGHT_LOG";
            case "BLOOD_PRESSURE", "BP" -> "BP_HOME";
            case "BLOOD_GLUCOSE", "GLUCOSE", "FPG" -> "GLUCOSE_CHECK";
            case "WATER" -> "WATER_LOG";
            default -> {
                String cat = upper(category, "");
                if ("METRIC".equals(cat) && "WEIGHT".equals(ref)) {
                    yield "WEIGHT_LOG";
                }
                yield null;
            }
        };
    }

    private static String mapBehavior(String behaviorType, String category) {
        String b = upper(behaviorType, null);
        if (b == null) {
            String cat = upper(category, "");
            return switch (cat) {
                case "WATER", "WATER_HABIT" -> "WATER_LOG";
                case "SLEEP", "SLEEP_HABIT" -> "SLEEP_LOG";
                case "DIET", "DIET_HABIT" -> "DIET_LOG";
                case "MONITOR_BP" -> "BP_HOME";
                case "MONITOR_GLUCOSE" -> "GLUCOSE_CHECK";
                default -> null;
            };
        }
        return switch (b) {
            case "POST_MEAL_WALK", "WALK" -> "WALK_POST_MEAL";
            case "GLUCOSE_MONITOR" -> "GLUCOSE_CHECK";
            case "BP_MONITOR" -> "BP_HOME";
            case "WEIGHT_LOG" -> "WEIGHT_LOG";
            case "WATER_INTAKE" -> "WATER_LOG";
            case "SLEEP_LOG" -> "SLEEP_LOG";
            case "MOOD_LOG" -> "MOOD_LOG";
            case "DIET_LOG" -> "DIET_LOG";
            default -> null;
        };
    }

    private static void remember(ObjectNode registry, String matchKey, String code) {
        if (registry != null && StringUtils.hasText(matchKey) && StringUtils.hasText(code)) {
            registry.put(matchKey, code);
        }
    }

    private static String fingerprint(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] dig = md.digest((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(dig).substring(0, 10).toUpperCase(Locale.ROOT);
        } catch (Exception e) {
            return Integer.toHexString(Math.abs((raw == null ? "" : raw).hashCode())).toUpperCase(Locale.ROOT);
        }
    }

    private static String normalizeTitleToken(String title) {
        if (!StringUtils.hasText(title)) {
            return "";
        }
        return title.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("[\\s　]+", "")
                .replaceAll("[^0-9a-z\\u4e00-\\u9fff]", "");
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v == null || v.isNull() || !v.isTextual() ? null : v.asText();
    }

    private static String upper(String raw, String def) {
        if (!StringUtils.hasText(raw)) {
            return def;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
