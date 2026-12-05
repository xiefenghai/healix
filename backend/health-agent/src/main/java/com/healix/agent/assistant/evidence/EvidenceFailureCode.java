package com.healix.agent.assistant.evidence;

/** P1-b：EvidenceValidator / finalize 失败码（对齐 v0.2 §4.1 / P1 设计 §3.2）。 */
public enum EvidenceFailureCode {
    IDENTITY_MISMATCH,
    NUMBER_UNSUPPORTED,
    UNIT_MISMATCH,
    METRIC_MISMATCH,
    PERIOD_MISMATCH,
    DIRECTION_MISMATCH,
    UNSUPPORTED_DETERMINATE_CLAIM,
    EVIDENCE_SET_UNAVAILABLE,
    INTERNAL_ERROR
}
