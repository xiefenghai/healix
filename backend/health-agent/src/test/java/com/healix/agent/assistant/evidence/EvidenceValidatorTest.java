package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.assistant.dto.EvidenceFact;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class EvidenceValidatorTest {

    private final EvidenceValidator validator = new EvidenceValidator();
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 5, 12, 0);
    private static final TurnIdentity ID = new TurnIdentity("a", "p", "t", "e1");

    @Test
    void identityMismatch_fails() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.delta", "1.2", "kg"),
                        "weight",
                        FactIdMappingRules.SEMANTIC_DELTA,
                        FactIdMappingRules.PERIOD_LAST_7_DAYS,
                        FactDirection.INCREASE,
                        "test",
                        true));
        EvidenceValidationResult r =
                validator.validate(set, new TurnIdentity("a", "other", "t", "e1"), "近一周体重上升了 1.2kg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.IDENTITY_MISMATCH));
    }

    @Test
    void deltaCorrect_pass() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.delta", "1.2", "kg"),
                        "WEIGHT",
                        FactIdMappingRules.SEMANTIC_DELTA,
                        FactIdMappingRules.PERIOD_LAST_7_DAYS,
                        FactDirection.INCREASE,
                        "test",
                        true));
        EvidenceValidationResult r = validator.validate(set, ID, "近一周体重上升了 1.2kg");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    @Test
    void directionMismatch_fails() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.delta", "1.2", "kg"),
                        "WEIGHT",
                        FactIdMappingRules.SEMANTIC_DELTA,
                        FactIdMappingRules.PERIOD_LAST_7_DAYS,
                        FactDirection.INCREASE,
                        "test",
                        true));
        EvidenceValidationResult r = validator.validate(set, ID, "最近体重下降了");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.DIRECTION_MISMATCH));
    }

    @Test
    void insufficientWithDeterminate_fails() {
        EvidenceSet set = new EvidenceSet(
                ID,
                true,
                EvidenceOverallStatus.INSUFFICIENT,
                false,
                List.of(),
                List.of(new MissingFact("WEIGHT_TREND_DELTA", "MISSING", true)),
                List.of(),
                List.of());
        EvidenceValidationResult r = validator.validate(set, ID, "目前体重是 71kg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.UNSUPPORTED_DETERMINATE_CLAIM));
    }

    @Test
    void empathyOnly_pass() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.latest", "71", "kg"),
                        "WEIGHT",
                        FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                        FactIdMappingRules.PERIOD_AS_OF,
                        FactDirection.N_A,
                        "test",
                        true));
        EvidenceValidationResult r = validator.validate(set, ID, "今天也要注意休息，慢慢来。");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    private static EvidenceSet setWith(AuthorizedFact... entries) {
        return new EvidenceSet(
                ID,
                true,
                EvidenceOverallStatus.AVAILABLE,
                true,
                List.of(entries),
                List.of(),
                List.of(),
                List.of());
    }

    private static EvidenceFact fact(String id, String value, String unit) {
        return new EvidenceFact(id, id, value, unit, T0, "vital_record", "s1");
    }
}
