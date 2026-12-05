package com.healix.agent.assistant.evidence;

import com.healix.core.assistant.dto.EvidenceFact;
import java.util.ArrayList;
import java.util.List;

/**
 * P1-a：将 EvidenceSet 投影为与 sheet 切断共享引用的快照（按字段复制 EvidenceFact）。
 */
public final class EvidenceSetSnapshots {

    private EvidenceSetSnapshots() {}

    /** @return null if src is null；否则深层隔离后的新 EvidenceSet */
    public static EvidenceSet defensiveCopy(EvidenceSet src) {
        if (src == null) {
            return null;
        }
        List<AuthorizedFact> entries = new ArrayList<>(src.entries().size());
        for (AuthorizedFact af : src.entries()) {
            if (af == null || af.fact() == null) {
                continue;
            }
            entries.add(copyAuthorized(af));
        }
        List<MissingFact> missingRequired = new ArrayList<>(src.missingRequired().size());
        for (MissingFact m : src.missingRequired()) {
            if (m != null) {
                missingRequired.add(new MissingFact(m.requiredFactKey(), m.reason(), m.required()));
            }
        }
        List<MissingFact> missingOptional = new ArrayList<>(src.missingOptional().size());
        for (MissingFact m : src.missingOptional()) {
            if (m != null) {
                missingOptional.add(new MissingFact(m.requiredFactKey(), m.reason(), m.required()));
            }
        }
        List<QueryFailure> failures = new ArrayList<>(src.queryFailures().size());
        for (QueryFailure q : src.queryFailures()) {
            if (q != null) {
                failures.add(new QueryFailure(q.toolCode(), q.a6Kind(), q.messageSanitized(), q.blocking()));
            }
        }
        TurnIdentity id = src.identity();
        TurnIdentity idCopy = id == null
                ? null
                : new TurnIdentity(id.accountId(), id.peopleId(), id.tenantId(), id.executionId());
        return new EvidenceSet(
                idCopy,
                src.requiresHealthFactGate(),
                src.overallStatus(),
                src.sufficientForAnswer(),
                entries,
                missingRequired,
                missingOptional,
                failures);
    }

    private static AuthorizedFact copyAuthorized(AuthorizedFact af) {
        EvidenceFact f = af.fact();
        EvidenceFact copy = new EvidenceFact(
                f.factId(),
                f.label(),
                f.value(),
                f.unit(),
                f.observedAt(),
                f.sourceTable(),
                f.sourceId());
        return new AuthorizedFact(
                copy,
                af.metric(),
                af.factSemantic(),
                af.period(),
                af.direction(),
                af.authorizationReason(),
                af.required());
    }
}
