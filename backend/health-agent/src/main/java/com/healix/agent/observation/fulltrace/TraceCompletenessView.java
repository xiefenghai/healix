package com.healix.agent.observation.fulltrace;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;

/** 某 Trace 完整性查询/reconcile 的不可变快照。 */
public final class TraceCompletenessView {

    private final String traceId;
    private final CompletenessStatus status;
    private final Set<CompletenessReasonCode> reasons;
    private final int expectCount;
    private final int evidenceCount;
    private final boolean headerCommitted;
    private final boolean detailsPending;
    private final boolean sealed;
    private final boolean ledgerLost;
    private final boolean present;

    private TraceCompletenessView(
            String traceId,
            CompletenessStatus status,
            Set<CompletenessReasonCode> reasons,
            int expectCount,
            int evidenceCount,
            boolean headerCommitted,
            boolean detailsPending,
            boolean sealed,
            boolean ledgerLost,
            boolean present) {
        this.traceId = Objects.requireNonNull(traceId, "traceId");
        this.status = Objects.requireNonNull(status, "status");
        this.reasons = Collections.unmodifiableSet(EnumSet.copyOf(reasons));
        this.expectCount = expectCount;
        this.evidenceCount = evidenceCount;
        this.headerCommitted = headerCommitted;
        this.detailsPending = detailsPending;
        this.sealed = sealed;
        this.ledgerLost = ledgerLost;
        this.present = present;
    }

    static TraceCompletenessView of(
            String traceId,
            CompletenessStatus status,
            Set<CompletenessReasonCode> reasons,
            int expectCount,
            int evidenceCount,
            boolean headerCommitted,
            boolean detailsPending,
            boolean sealed,
            boolean ledgerLost,
            boolean present) {
        Set<CompletenessReasonCode> copy =
                reasons == null || reasons.isEmpty()
                        ? EnumSet.noneOf(CompletenessReasonCode.class)
                        : EnumSet.copyOf(reasons);
        return new TraceCompletenessView(
                traceId,
                status,
                copy,
                expectCount,
                evidenceCount,
                headerCommitted,
                detailsPending,
                sealed,
                ledgerLost,
                present);
    }

    /** 账本不存在/不可恢复时的 UNKNOWN 视图。 */
    static TraceCompletenessView lost(String traceId) {
        return of(
                traceId,
                CompletenessStatus.UNKNOWN,
                EnumSet.of(CompletenessReasonCode.LEDGER_LOST),
                0,
                0,
                false,
                false,
                true,
                true,
                false);
    }

    public String traceId() {
        return traceId;
    }

    public CompletenessStatus status() {
        return status;
    }

    public Set<CompletenessReasonCode> reasons() {
        return reasons;
    }

    public boolean hasReason(CompletenessReasonCode code) {
        return reasons.contains(code);
    }

    public int expectCount() {
        return expectCount;
    }

    public int evidenceCount() {
        return evidenceCount;
    }

    public boolean headerCommitted() {
        return headerCommitted;
    }

    public boolean detailsPending() {
        return detailsPending;
    }

    public boolean sealed() {
        return sealed;
    }

    public boolean ledgerLost() {
        return ledgerLost;
    }

    /** 进程内是否仍持有该 Trace 账本条目。 */
    public boolean present() {
        return present;
    }
}
