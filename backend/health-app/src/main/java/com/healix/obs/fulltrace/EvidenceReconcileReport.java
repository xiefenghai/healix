package com.healix.obs.fulltrace;

import com.healix.agent.observation.fulltrace.TraceCompletenessView;

import java.util.Objects;

/** 3-B.7：Expect ↔ Evidence 对账报告（内存事实，不改 Schema）。 */
public final class EvidenceReconcileReport {

    private final String traceId;
    private final TraceCompletenessView ledgerView;
    private final PublishedCompleteness published;
    private final long orphanAggregateTotal;

    public EvidenceReconcileReport(
            String traceId,
            TraceCompletenessView ledgerView,
            PublishedCompleteness published,
            long orphanAggregateTotal) {
        this.traceId = Objects.requireNonNull(traceId);
        this.ledgerView = Objects.requireNonNull(ledgerView);
        this.published = Objects.requireNonNull(published);
        this.orphanAggregateTotal = orphanAggregateTotal;
    }

    public String traceId() {
        return traceId;
    }

    public TraceCompletenessView ledgerView() {
        return ledgerView;
    }

    public PublishedCompleteness published() {
        return published;
    }

    public long orphanAggregateTotal() {
        return orphanAggregateTotal;
    }

    public int expectCount() {
        return ledgerView.expectCount();
    }

    public int evidenceCount() {
        return ledgerView.evidenceCount();
    }

    /** 禁止用计数相等单独推导完整性。 */
    public boolean countsEqualButNotProofOfComplete() {
        return expectCount() == evidenceCount() && expectCount() > 0 && !published.isComplete();
    }
}
