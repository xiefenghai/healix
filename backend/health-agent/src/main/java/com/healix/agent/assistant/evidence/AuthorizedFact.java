package com.healix.agent.assistant.evidence;

import com.healix.core.assistant.dto.EvidenceFact;

/**
 * 授权投影层：保留原始 {@link EvidenceFact} 引用，补齐 Mapping 语义。不臆造 value。
 */
public record AuthorizedFact(
        EvidenceFact fact,
        String metric,
        String factSemantic,
        String period,
        FactDirection direction,
        String authorizationReason,
        boolean required) {

    public AuthorizedFact {
        if (fact == null) {
            throw new IllegalArgumentException("fact required");
        }
        metric = metric == null ? "" : metric;
        factSemantic = factSemantic == null ? "" : factSemantic;
        period = period == null ? "" : period;
        direction = direction == null ? FactDirection.N_A : direction;
        authorizationReason = authorizationReason == null ? "" : authorizationReason;
    }

    public String factId() {
        return fact.factId();
    }
}
