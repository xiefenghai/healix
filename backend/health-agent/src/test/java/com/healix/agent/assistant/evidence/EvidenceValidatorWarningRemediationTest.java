package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.planning.HealthTimeRange;
import com.healix.core.assistant.dto.EvidenceFact;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** W2/W3/W5 遗留专项：正向 / 反向 / 边界。 */
class EvidenceValidatorWarningRemediationTest {

    private final EvidenceValidator validator = new EvidenceValidator();
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 5, 12, 0);
    private static final TurnIdentity ID = new TurnIdentity("a", "p", "t", "e1");

    // ---------- W2 period / question time ----------

    @Test
    void w2_last30DaysClaim_vs_last7Auth_periodMismatch() {
        EvidenceSet set = deltaWeight("1.2");
        EvidenceValidationResult r = validator.validate(set, ID, "近30天体重上升了 1.2kg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.PERIOD_MISMATCH));
    }

    @Test
    void w2_last7DaysClaim_matches() {
        EvidenceSet set = deltaWeight("1.2");
        EvidenceValidationResult r = validator.validate(set, ID, "近一周体重上升了 1.2kg");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    @Test
    void w2_questionCurrent_rejectsDeltaClaim() {
        EvidenceSet set = deltaWeight("1.2");
        EvidenceValidationResult r =
                validator.validate(set, ID, "近一周体重上升了 1.2kg", HealthTimeRange.CURRENT);
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.PERIOD_MISMATCH));
    }

    @Test
    void w2_unspecifiedQuestion_allowsDelta() {
        EvidenceSet set = deltaWeight("1.2");
        EvidenceValidationResult r =
                validator.validate(set, ID, "近一周体重上升了 1.2kg", HealthTimeRange.UNSPECIFIED);
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    // ---------- W3 numeric tolerance ----------

    @Test
    void w3_exactMismatch_withoutApprox_fails() {
        EvidenceSet set = currentWeight("71.2");
        EvidenceValidationResult r = validator.validate(set, ID, "目前体重是 71kg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.NUMBER_UNSUPPORTED));
    }

    @Test
    void w3_approxWithinTolerance_pass() {
        EvidenceSet set = currentWeight("71.2");
        EvidenceValidationResult r = validator.validate(set, ID, "目前体重约 71kg");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    @Test
    void w3_approxOutsideTolerance_fails() {
        EvidenceSet set = currentWeight("73.0");
        EvidenceValidationResult r = validator.validate(set, ID, "目前体重约 71kg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
    }

    @Test
    void w3_jinToKg_unitConversion_exact() {
        // 142 斤 = 71 kg
        EvidenceSet set = currentWeight("71");
        EvidenceValidationResult r = validator.validate(set, ID, "目前体重是 142斤");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    @Test
    void w3_bpExactPair_required() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.bp.latest", "165/98", "mmHg"),
                        "bloodPressure",
                        FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                        FactIdMappingRules.PERIOD_AS_OF,
                        FactDirection.N_A,
                        "test",
                        true));
        assertEquals(
                EvidenceValidationOutcome.PASS,
                validator.validate(set, ID, "血压是 165/98").outcome());
        assertEquals(
                EvidenceValidationOutcome.FAIL,
                validator.validate(set, ID, "血压是 165/99").outcome());
    }

    // ---------- W5 coverage ----------

    @Test
    void w5_bmiClaim_withoutAuth_metricMismatch() {
        EvidenceSet set = currentWeight("71");
        EvidenceValidationResult r = validator.validate(set, ID, "BMI 是 24.5");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.METRIC_MISMATCH));
    }

    @Test
    void w5_sysOnly_cannotMatchBpPair() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.bp.latest", "154/76", "mmHg"),
                        "bloodPressure",
                        FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                        FactIdMappingRules.PERIOD_AS_OF,
                        FactDirection.N_A,
                        "test",
                        true));
        EvidenceValidationResult r = validator.validate(set, ID, "收缩压154mmHg");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
    }

    @Test
    void w5_glucoseDelta_directionMismatch() {
        EvidenceSet set = setWith(
                new AuthorizedFact(
                        fact("trend.BLOOD_GLUCOSE.delta", "0.5", "mmol/L"),
                        "bloodGlucose",
                        FactIdMappingRules.SEMANTIC_DELTA,
                        FactIdMappingRules.PERIOD_LAST_7_DAYS,
                        FactDirection.INCREASE,
                        "test",
                        true));
        EvidenceValidationResult r = validator.validate(set, ID, "近一周血糖下降了");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.DIRECTION_MISMATCH));
    }

    @Test
    void w5_empathy_noClaim_pass() {
        EvidenceSet set = currentWeight("71");
        EvidenceValidationResult r = validator.validate(set, ID, "体重管理很重要，慢慢来。");
        assertEquals(EvidenceValidationOutcome.PASS, r.outcome());
    }

    @Test
    void w5_crossMetricLeak_fails() {
        // 仅授权体重时，草稿夹带血糖数 → FAIL
        EvidenceSet set = currentWeight("71");
        EvidenceValidationResult r = validator.validate(set, ID, "近7天暂无血压记录。血糖是 15.0mmol/L。");
        assertEquals(EvidenceValidationOutcome.FAIL, r.outcome());
        assertTrue(r.failureCodes().contains(EvidenceFailureCode.METRIC_MISMATCH));
    }

    private static EvidenceSet deltaWeight(String delta) {
        return setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.delta", delta, "kg"),
                        "WEIGHT",
                        FactIdMappingRules.SEMANTIC_DELTA,
                        FactIdMappingRules.PERIOD_LAST_7_DAYS,
                        FactDirection.INCREASE,
                        "test",
                        true));
    }

    private static EvidenceSet currentWeight(String value) {
        return setWith(
                new AuthorizedFact(
                        fact("trend.WEIGHT.latest", value, "kg"),
                        "WEIGHT",
                        FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                        FactIdMappingRules.PERIOD_AS_OF,
                        FactDirection.N_A,
                        "test",
                        true));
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
