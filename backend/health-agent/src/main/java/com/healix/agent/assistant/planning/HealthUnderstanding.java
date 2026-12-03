package com.healix.agent.assistant.planning;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 模型驱动的统一健康问题理解结果（本轮一次）。
 *
 * <p>供 {@link HealthDataRequirementPlanner} 消费；不得携带 peopleId / tenantId / inCare / 权限等可信上下文。
 * 不再投影为 AnswerRequirement。
 */
public record HealthUnderstanding(
        HealthIntentKind intentKind,
        List<HealthTopic> topics,
        List<HealthFacet> facets,
        HealthTimeRange timeRange,
        boolean clarificationRequired,
        String clarificationReason) {

    public HealthUnderstanding {
        topics = topics == null ? List.of() : List.copyOf(topics);
        facets = facets == null ? List.of() : List.copyOf(facets);
        if (timeRange == null) {
            timeRange = HealthTimeRange.UNSPECIFIED;
        }
        if (clarificationReason == null) {
            clarificationReason = "";
        }
    }

    public static HealthUnderstanding unknown(boolean clarificationRequired, String reason) {
        return new HealthUnderstanding(
                HealthIntentKind.UNKNOWN,
                List.of(),
                List.of(),
                HealthTimeRange.UNSPECIFIED,
                clarificationRequired,
                reason == null ? "" : reason);
    }

    /**
     * 投影为既有 Planner 输入。DIRECTION → 规划侧按 TREND 取数；STATUS 保留为 STATUS facet。
     */
    public HealthIntentResult toIntentResult() {
        if (intentKind == null || intentKind == HealthIntentKind.UNKNOWN) {
            return HealthIntentResult.unknown(clarificationRequired);
        }
        List<HealthSubQuestion> subQuestions = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        List<HealthTopic> topicList = topics.isEmpty() ? List.of(HealthTopic.BODY_STATUS) : topics;
        List<HealthFacet> facetList = facets.isEmpty() ? List.of() : facets;
        if (facetList.isEmpty()) {
            return HealthIntentResult.unknown(true);
        }
        for (HealthTopic topic : topicList) {
            if (topic == null || topic == HealthTopic.BODY_STATUS && facetList.isEmpty()) {
                continue;
            }
            for (HealthFacet facet : facetList) {
                if (facet == null) {
                    continue;
                }
                HealthFacet planFacet = facet == HealthFacet.DIRECTION ? HealthFacet.TREND : facet;
                HealthTopic planTopic = planTopicFor(topic, planFacet);
                String key = planTopic.name() + "|" + planFacet.name();
                if (!seen.add(key)) {
                    continue;
                }
                subQuestions.add(
                        new HealthSubQuestion("q" + (subQuestions.size() + 1), planTopic, planFacet));
            }
        }
        if (subQuestions.isEmpty()) {
            return HealthIntentResult.unknown(true);
        }
        HealthIntentKind kind =
                subQuestions.size() == 1 ? HealthIntentKind.SINGLE : HealthIntentKind.COMPOSITE;
        List<HealthFacet> outFacets = subQuestions.stream().map(HealthSubQuestion::facet).distinct().toList();
        List<HealthTopic> outTopics = subQuestions.stream().map(HealthSubQuestion::topic).distinct().toList();
        return new HealthIntentResult(
                kind, outTopics, subQuestions, outFacets, kind == HealthIntentKind.SINGLE ? 1.0 : 0.9, clarificationRequired);
    }

    private static HealthTopic planTopicFor(HealthTopic topic, HealthFacet facet) {
        if (facet == HealthFacet.GOAL_PROGRESS
                || facet == HealthFacet.GOAL_REMAINING
                || facet == HealthFacet.STATUS) {
            if (topic == HealthTopic.WEIGHT
                    || topic == HealthTopic.BLOOD_PRESSURE
                    || topic == HealthTopic.BLOOD_GLUCOSE
                    || topic == HealthTopic.BMI
                    || topic == HealthTopic.GOAL) {
                return topic == HealthTopic.GOAL ? HealthTopic.GOAL : topic;
            }
            return HealthTopic.GOAL;
        }
        if (facet == HealthFacet.PLAN_TODAY || facet == HealthFacet.PLAN_EXECUTION) {
            return HealthTopic.PLAN;
        }
        if (facet == HealthFacet.SERVICE) {
            return HealthTopic.SERVICE;
        }
        if (facet == HealthFacet.CAPABILITIES) {
            return HealthTopic.CAPABILITIES;
        }
        return topic;
    }
}
