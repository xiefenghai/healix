package com.healix.agent.assistant.evidence;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 本轮问题授权事实视图（v0.2 §2.3）。随 Turn 生命周期，禁止跨 Turn 复用。 */
public final class EvidenceSet {

    private final TurnIdentity identity;
    private final boolean requiresHealthFactGate;
    private final EvidenceOverallStatus overallStatus;
    private final boolean sufficientForAnswer;
    private final List<AuthorizedFact> entries;
    private final List<MissingFact> missingRequired;
    private final List<MissingFact> missingOptional;
    private final List<QueryFailure> queryFailures;
    private final Set<String> authorizedFactIds;

    public EvidenceSet(
            TurnIdentity identity,
            boolean requiresHealthFactGate,
            EvidenceOverallStatus overallStatus,
            boolean sufficientForAnswer,
            List<AuthorizedFact> entries,
            List<MissingFact> missingRequired,
            List<MissingFact> missingOptional,
            List<QueryFailure> queryFailures) {
        this.identity = identity;
        this.requiresHealthFactGate = requiresHealthFactGate;
        this.overallStatus = overallStatus == null ? EvidenceOverallStatus.INSUFFICIENT : overallStatus;
        this.sufficientForAnswer = sufficientForAnswer;
        this.entries = entries == null ? List.of() : List.copyOf(entries);
        this.missingRequired = missingRequired == null ? List.of() : List.copyOf(missingRequired);
        this.missingOptional = missingOptional == null ? List.of() : List.copyOf(missingOptional);
        this.queryFailures = queryFailures == null ? List.of() : List.copyOf(queryFailures);
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (AuthorizedFact e : this.entries) {
            if (e != null && e.factId() != null) {
                ids.add(e.factId());
            }
        }
        this.authorizedFactIds = Set.copyOf(ids);
    }

    public TurnIdentity identity() {
        return identity;
    }

    public boolean requiresHealthFactGate() {
        return requiresHealthFactGate;
    }

    public EvidenceOverallStatus overallStatus() {
        return overallStatus;
    }

    public boolean sufficientForAnswer() {
        return sufficientForAnswer;
    }

    public List<AuthorizedFact> entries() {
        return entries;
    }

    public List<MissingFact> missingRequired() {
        return missingRequired;
    }

    public List<MissingFact> missingOptional() {
        return missingOptional;
    }

    public List<QueryFailure> queryFailures() {
        return queryFailures;
    }

    public Set<String> authorizedFactIds() {
        return authorizedFactIds;
    }

    /** 使用前身份再确认（不得只依赖构建时写入）。 */
    public boolean matchesTurn(TurnIdentity current) {
        return identity != null && identity.matchesStrict(current);
    }
}
