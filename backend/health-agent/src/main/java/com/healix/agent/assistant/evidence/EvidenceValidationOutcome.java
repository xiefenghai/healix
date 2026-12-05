package com.healix.agent.assistant.evidence;

public enum EvidenceValidationOutcome {
    PASS,
    FAIL,
    ERROR,
    /** Guard PHRASE_BLOCK 短路，或未适用健康闸门。 */
    SKIPPED
}
