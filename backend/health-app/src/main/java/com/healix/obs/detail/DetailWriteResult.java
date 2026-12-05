package com.healix.obs.detail;

import com.healix.agent.observation.fulltrace.EvidenceOutcome;

import java.util.Objects;

/**
 * Writer 逐条明细结果（C2）：粒度 (traceId, detailId)。
 * <p>{@link EvidenceOutcome#UNCERTAIN} 仅用于真实不确定路径，禁止启发式。
 */
public final class DetailWriteResult {

    private final String traceId;
    private final String detailId;
    private final EvidenceOutcome outcome;

    public DetailWriteResult(String traceId, String detailId, EvidenceOutcome outcome) {
        this.traceId = Objects.requireNonNull(traceId, "traceId");
        this.detailId = Objects.requireNonNull(detailId, "detailId");
        this.outcome = Objects.requireNonNull(outcome, "outcome");
    }

    public String traceId() {
        return traceId;
    }

    public String detailId() {
        return detailId;
    }

    public EvidenceOutcome outcome() {
        return outcome;
    }

    public static DetailWriteResult success(String traceId, String detailId) {
        return new DetailWriteResult(traceId, detailId, EvidenceOutcome.SUCCESS);
    }

    public static DetailWriteResult failed(String traceId, String detailId) {
        return new DetailWriteResult(traceId, detailId, EvidenceOutcome.FAILED);
    }

    public static DetailWriteResult uncertain(String traceId, String detailId) {
        return new DetailWriteResult(traceId, detailId, EvidenceOutcome.UNCERTAIN);
    }
}
