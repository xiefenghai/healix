package com.healix.obs.fulltrace;

import com.healix.agent.observation.fulltrace.CompletenessStatus;
import com.healix.obs.collection.CollectionProfile;

import java.util.Objects;
import java.util.Set;

/**
 * L2 对外唯一权威完整性发布结果（D15）。
 * <p>不得把 L0 Ledger reconcile 原样外泄为 COMPLETE。
 */
public final class PublishedCompleteness {

    private final String traceId;
    private final CompletenessStatus publishedStatus;
    private final CompletenessStatus ledgerRawStatus;
    private final String bridgeGateReason;
    private final CollectionProfile collectionProfile;
    private final Set<String> reasons;

    public PublishedCompleteness(
            String traceId,
            CompletenessStatus publishedStatus,
            CompletenessStatus ledgerRawStatus,
            String bridgeGateReason,
            CollectionProfile collectionProfile,
            Set<String> reasons) {
        this.traceId = Objects.requireNonNull(traceId);
        this.publishedStatus = Objects.requireNonNull(publishedStatus);
        this.ledgerRawStatus = ledgerRawStatus;
        this.bridgeGateReason = bridgeGateReason;
        this.collectionProfile = collectionProfile;
        this.reasons = reasons == null ? Set.of() : Set.copyOf(reasons);
    }

    public String traceId() {
        return traceId;
    }

    public CompletenessStatus publishedStatus() {
        return publishedStatus;
    }

    public CompletenessStatus ledgerRawStatus() {
        return ledgerRawStatus;
    }

    public String bridgeGateReason() {
        return bridgeGateReason;
    }

    public CollectionProfile collectionProfile() {
        return collectionProfile;
    }

    public Set<String> reasons() {
        return reasons;
    }

    public boolean isComplete() {
        return publishedStatus == CompletenessStatus.COMPLETE;
    }
}
