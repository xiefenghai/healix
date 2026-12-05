package com.healix.agent.observation.stageio;

import com.healix.agent.assistant.evidence.AuthorizedFact;
import com.healix.agent.assistant.evidence.EvidenceSet;
import com.healix.agent.assistant.evidence.QueryFailure;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthUnderstanding;
import com.healix.core.assistant.dto.EvidenceFact;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 节点载荷构造（只读快照，不改业务对象）。 */
public final class StageIoPayloads {

    private StageIoPayloads() {}

    public static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (kv == null) {
            return m;
        }
        for (int i = 0; i + 1 < kv.length; i += 2) {
            Object k = kv[i];
            if (k == null) {
                continue;
            }
            m.put(String.valueOf(k), kv[i + 1]);
        }
        return m;
    }

    public static Map<String, Object> understanding(HealthUnderstanding u) {
        if (u == null) {
            return Map.of("present", false);
        }
        List<String> topics = new ArrayList<>();
        if (u.topics() != null) {
            u.topics().forEach(t -> topics.add(t == null ? null : t.name()));
        }
        return mapOf(
                "present", true,
                "intentKind", u.intentKind() == null ? null : u.intentKind().name(),
                "timeRange", u.timeRange() == null ? null : u.timeRange().name(),
                "topics", topics,
                "clarificationRequired", u.clarificationRequired(),
                "clarificationReason", u.clarificationReason());
    }

    public static Map<String, Object> plan(HealthDataRequirementPlan plan) {
        if (plan == null) {
            return Map.of("present", false);
        }
        return mapOf(
                "present", true,
                "requiredFacts", plan.requiredFacts(),
                "requiredTools", plan.requiredTools(),
                "prefetchTools", plan.prefetchTools(),
                "unsupportedRequirements", plan.unsupportedRequirements(),
                "clarificationRequired", plan.clarificationRequired(),
                "intentKind",
                plan.intent() == null || plan.intent().intentKind() == null
                        ? null
                        : plan.intent().intentKind().name());
    }

    public static Map<String, Object> evidenceSet(EvidenceSet set) {
        if (set == null) {
            return Map.of("present", false);
        }
        List<Map<String, Object>> authorized = new ArrayList<>();
        for (AuthorizedFact f : set.entries()) {
            if (f == null) {
                continue;
            }
            EvidenceFact ef = f.fact();
            authorized.add(mapOf(
                    "factId", f.factId(),
                    "metric", f.metric(),
                    "factSemantic", f.factSemantic(),
                    "period", f.period(),
                    "direction", f.direction() == null ? null : f.direction().name(),
                    "authorizationReason", f.authorizationReason(),
                    "required", f.required(),
                    "value", ef == null ? null : ef.value(),
                    "unit", ef == null ? null : ef.unit(),
                    "label", ef == null ? null : ef.label(),
                    "observedAt", ef == null || ef.observedAt() == null ? null : ef.observedAt().toString()));
        }
        List<Map<String, Object>> failures = new ArrayList<>();
        for (QueryFailure qf : set.queryFailures()) {
            if (qf == null) {
                continue;
            }
            failures.add(mapOf(
                    "toolCode", qf.toolCode(),
                    "a6Kind", qf.a6Kind(),
                    "messageSanitized", qf.messageSanitized(),
                    "blocking", qf.blocking()));
        }
        return mapOf(
                "present", true,
                "overallStatus", set.overallStatus() == null ? null : set.overallStatus().name(),
                "requiresHealthFactGate", set.requiresHealthFactGate(),
                "sufficientForAnswer", set.sufficientForAnswer(),
                "authorizedFacts", authorized,
                "missingRequired", set.missingRequired(),
                "queryFailures", failures,
                "authorizedFactIds", set.authorizedFactIds(),
                "identity", set.identity() == null
                        ? null
                        : mapOf(
                                "accountId", set.identity().accountId(),
                                "peopleId", set.identity().peopleId(),
                                "tenantId", set.identity().tenantId(),
                                "executionId", set.identity().executionId()));
    }
}
