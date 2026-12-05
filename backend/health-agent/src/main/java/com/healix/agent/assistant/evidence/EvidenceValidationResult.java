package com.healix.agent.assistant.evidence;

import java.util.List;

public record EvidenceValidationResult(
        EvidenceValidationOutcome outcome, List<EvidenceFailureCode> failureCodes, List<String> details) {

    public EvidenceValidationResult {
        outcome = outcome == null ? EvidenceValidationOutcome.ERROR : outcome;
        failureCodes = failureCodes == null ? List.of() : List.copyOf(failureCodes);
        details = details == null ? List.of() : List.copyOf(details);
    }

    public static EvidenceValidationResult pass() {
        return new EvidenceValidationResult(EvidenceValidationOutcome.PASS, List.of(), List.of());
    }

    public static EvidenceValidationResult fail(EvidenceFailureCode code, String detail) {
        return new EvidenceValidationResult(
                EvidenceValidationOutcome.FAIL,
                List.of(code),
                detail == null || detail.isBlank() ? List.of() : List.of(detail));
    }

    public static EvidenceValidationResult fail(List<EvidenceFailureCode> codes, List<String> details) {
        return new EvidenceValidationResult(EvidenceValidationOutcome.FAIL, codes, details);
    }

    public static EvidenceValidationResult error(String detail) {
        return new EvidenceValidationResult(
                EvidenceValidationOutcome.ERROR,
                List.of(EvidenceFailureCode.INTERNAL_ERROR),
                detail == null || detail.isBlank() ? List.of() : List.of(detail));
    }
}
