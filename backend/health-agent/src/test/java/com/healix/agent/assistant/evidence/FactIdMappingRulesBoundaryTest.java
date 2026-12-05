package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * P3：Mapping 授权边界正反向测试。禁止把 PENDING_MAPPING / PROPOSED / 未登记当已授权。
 */
class FactIdMappingRulesBoundaryTest {

    @Test
    void verifiedExactIds_authorized() {
        assertTrue(FactIdMappingRules.isAuthorizedFactId(FactIdMappingRules.FID_WEIGHT_DELTA));
        assertTrue(FactIdMappingRules.isAuthorizedFactId(FactIdMappingRules.FID_WEIGHT_LATEST));
        assertTrue(FactIdMappingRules.isAuthorizedFactId(FactIdMappingRules.FID_GLUCOSE_DELTA));
        assertTrue(FactIdMappingRules.isAuthorizedFactId(FactIdMappingRules.FID_BP_LATEST));
        assertTrue(FactIdMappingRules.isAuthorizedFactId(FactIdMappingRules.FID_PLAN_DONE));
    }

    @Test
    void pendingOrUnmapped_notAuthorized() {
        assertFalse(FactIdMappingRules.isAuthorizedFactId("trend.BLOOD_PRESSURE.delta"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("trend.BMI.delta"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("trend.BMI.latest"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("trend.bp.DELTA")); // 大小写敏感
        assertFalse(FactIdMappingRules.isAuthorizedFactId("plan.task.1"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("unknown.fact"));
    }

    @Test
    void pendingMappingRequiredFacts_stillGateButNotSufficientAlone() {
        assertTrue(FactIdMappingRules.isPendingMappingRequiredFact(FactIdMappingRules.RF_BP_TREND));
        assertTrue(FactIdMappingRules.isPendingMappingRequiredFact(FactIdMappingRules.RF_BMI_TREND));
        assertTrue(FactIdMappingRules.requiresHealthFactGate(List.of(FactIdMappingRules.RF_BP_TREND)));
    }

    @Test
    void goalSuffix_authorizedPatternsOnly() {
        assertTrue(FactIdMappingRules.isAuthorizedFactId("goal.g1.progressPct"));
        assertTrue(FactIdMappingRules.isAuthorizedFactId("goal.g1.current"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("goal.g1.proposedField"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("goal..progressPct"));
    }

    @Test
    void capabilities_doesNotRequireHealthGate() {
        assertFalse(FactIdMappingRules.requiresHealthFactGate(List.of(FactIdMappingRules.RF_CAPABILITIES)));
        assertFalse(FactIdMappingRules.requiresHealthFactGate(List.of(FactIdMappingRules.RF_SERVICE)));
    }
}
