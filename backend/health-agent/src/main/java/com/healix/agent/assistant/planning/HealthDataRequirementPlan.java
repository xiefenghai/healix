package com.healix.agent.assistant.planning;

import java.util.List;

/**
 * HealthDataRequirementPlanner 输出。
 *
 * <p>只表达「需要什么」；不执行 Tool、不证明事实存在或已接地。
 */
public record HealthDataRequirementPlan(
        HealthIntentResult intent,
        List<String> requiredFacts,
        List<String> requiredTools,
        List<String> prefetchTools,
        List<String> unsupportedRequirements,
        List<String> freeCareHints,
        boolean clarificationRequired) {

    public HealthDataRequirementPlan {
        requiredFacts = requiredFacts == null ? List.of() : List.copyOf(requiredFacts);
        requiredTools = requiredTools == null ? List.of() : List.copyOf(requiredTools);
        prefetchTools = prefetchTools == null ? List.of() : List.copyOf(prefetchTools);
        unsupportedRequirements =
                unsupportedRequirements == null ? List.of() : List.copyOf(unsupportedRequirements);
        freeCareHints = freeCareHints == null ? List.of() : List.copyOf(freeCareHints);
    }
}
