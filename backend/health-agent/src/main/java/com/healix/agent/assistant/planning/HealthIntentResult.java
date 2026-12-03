package com.healix.agent.assistant.planning;

import java.util.List;

/**
 * HealthIntentResolver 输出。
 *
 * <p>不负责接地、不负责选 Tool、不访问数据。
 */
public record HealthIntentResult(
        HealthIntentKind intentKind,
        List<HealthTopic> topics,
        List<HealthSubQuestion> subQuestions,
        List<HealthFacet> facets,
        double confidence,
        boolean clarificationRequired) {

    public HealthIntentResult {
        topics = topics == null ? List.of() : List.copyOf(topics);
        subQuestions = subQuestions == null ? List.of() : List.copyOf(subQuestions);
        facets = facets == null ? List.of() : List.copyOf(facets);
    }

    public static HealthIntentResult unknown(boolean clarificationRequired) {
        return new HealthIntentResult(
                HealthIntentKind.UNKNOWN,
                List.of(),
                List.of(),
                List.of(),
                0.0,
                clarificationRequired);
    }
}
