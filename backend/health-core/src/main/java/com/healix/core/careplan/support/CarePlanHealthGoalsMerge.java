package com.healix.core.careplan.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.util.StringUtils;

/** 完整重新生成时合并保护人工/医确目标。 */
public final class CarePlanHealthGoalsMerge {

    private CarePlanHealthGoalsMerge() {}

    public static ObjectNode mergePreservingStaff(JsonNode previous, JsonNode incomingLlm) {
        ObjectNode prev = CarePlanHealthGoalsSupport.toV9View(previous);
        ObjectNode neu = CarePlanHealthGoalsSupport.toV9View(incomingLlm);
        if (CarePlanHealthGoalsSupport.isEmpty(prev)) {
            return neu;
        }
        if (CarePlanHealthGoalsSupport.isEmpty(neu)) {
            return prev;
        }

        Map<String, ObjectNode> protectedByMatch = new LinkedHashMap<>();
        List<ObjectNode> protectedOrphans = new ArrayList<>();
        for (JsonNode n : prev.path("items")) {
            if (!(n instanceof ObjectNode item) || !isProtected(item)) {
                continue;
            }
            String mk = item.path("matchKey").asText(null);
            if (!StringUtils.hasText(mk)) {
                mk = CarePlanHealthGoalsIdSupport.goalMatchKey(item);
            }
            if (StringUtils.hasText(mk) && !protectedByMatch.containsKey(mk)) {
                protectedByMatch.put(mk, item.deepCopy());
            } else {
                protectedOrphans.add(item.deepCopy());
            }
        }

        ArrayNode outItems = JsonUtils.mapper().createArrayNode();
        for (JsonNode n : neu.path("items")) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            String mk = item.path("matchKey").asText(null);
            if (!StringUtils.hasText(mk)) {
                mk = CarePlanHealthGoalsIdSupport.goalMatchKey(item);
            }
            if (StringUtils.hasText(mk) && protectedByMatch.containsKey(mk)) {
                ObjectNode kept = protectedByMatch.remove(mk);
                kept.put("source", CarePlanHealthGoalsSupport.SOURCE_MERGED);
                outItems.add(kept);
            } else {
                outItems.add(item.deepCopy());
            }
        }
        for (ObjectNode left : protectedByMatch.values()) {
            outItems.add(left);
        }
        for (ObjectNode orphan : protectedOrphans) {
            outItems.add(orphan);
        }

        ObjectNode out = neu.deepCopy();
        out.set("items", outItems);
        // RESOLVER + 不分配新 id：只做 CORE 截断与字段归一，避免重发 goalId
        return CarePlanHealthGoalsSupport.normalizeV9(
                out, CarePlanHealthGoalsWriteChannel.RESOLVER, null, false);
    }

    private static boolean isProtected(ObjectNode item) {
        if (item.path("staffLocked").asBoolean(false)) {
            return true;
        }
        String source = item.path("source").asText("");
        if (CarePlanHealthGoalsSupport.SOURCE_STAFF.equalsIgnoreCase(source)) {
            return true;
        }
        String st = item.path("doctorConfirm").path("status").asText("");
        return "CONFIRMED".equalsIgnoreCase(st)
                || "PENDING".equalsIgnoreCase(st)
                || "STALE".equalsIgnoreCase(st);
    }
}
