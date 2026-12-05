package com.healix.agent.assistant.evidence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.agent.assistant.planning.HealthIntentResult;
import com.healix.agent.assistant.react.PatientAssistantTurnContext;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class EvidenceSetBuilderTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 3, 5, 12, 0);

    @AfterEach
    void cleanupTurn() {
        PatientAssistantTurnContext.close();
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
    }

    @Test
    void weightCurrent_care_branchA_goalCurrent_withoutLatest_sufficient() {
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "GOALS", "goal.w1.current", "70", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, true);
        assertTrue(set.sufficientForAnswer());
        assertEquals(Set.of("goal.w1.current"), set.authorizedFactIds());
        assertFalse(set.authorizedFactIds().contains(FactIdMappingRules.FID_WEIGHT_LATEST));
    }

    @Test
    void weightCurrent_care_noGoal_nonStaleLatest_branchB() {
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, true);
        assertTrue(set.sufficientForAnswer());
        assertEquals(Set.of(FactIdMappingRules.FID_WEIGHT_LATEST), set.authorizedFactIds());
    }

    @Test
    void weightCurrent_care_noGoal_staleLatest_insufficient() {
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71", "kg");
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_STALE, "较早的记录", null);
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, true);
        assertFalse(set.sufficientForAnswer());
        assertTrue(set.missingRequired().stream().anyMatch(m -> "STALE".equals(m.reason())));
    }

    @Test
    void weightCurrent_free_latest_sufficient() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, false);
        assertTrue(set.sufficientForAnswer());
        assertEquals(Set.of(FactIdMappingRules.FID_WEIGHT_LATEST), set.authorizedFactIds());
    }

    @Test
    void weightCurrent_free_onlyGoalCurrent_insufficient_noBranchA() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "GOALS", "goal.w1.current", "70", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, false);
        assertFalse(set.sufficientForAnswer());
        assertTrue(set.authorizedFactIds().isEmpty());
    }

    @Test
    void weightTrendDelta_projectsDelta_andOptionalLatest() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_DELTA, "+1", "kg");
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_TREND_DELTA), sheet, false);
        assertTrue(set.sufficientForAnswer());
        assertTrue(set.authorizedFactIds().contains(FactIdMappingRules.FID_WEIGHT_DELTA));
        assertTrue(set.authorizedFactIds().contains(FactIdMappingRules.FID_WEIGHT_LATEST));
        AuthorizedFact delta =
                set.entries().stream()
                        .filter(e -> FactIdMappingRules.FID_WEIGHT_DELTA.equals(e.factId()))
                        .findFirst()
                        .orElseThrow();
        assertEquals(FactIdMappingRules.SEMANTIC_DELTA, delta.factSemantic());
        assertEquals(FactDirection.INCREASE, delta.direction());
    }

    @Test
    void weightLatest_currentValue_noDirectionFromPositive() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_LATEST, "71", "kg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, false);
        AuthorizedFact cur = set.entries().get(0);
        assertEquals(FactIdMappingRules.SEMANTIC_CURRENT_VALUE, cur.factSemantic());
        assertEquals(FactDirection.N_A, cur.direction());
    }

    @Test
    void glucose_current_and_trend_units_mmolL() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_GLUCOSE_LATEST, "5.6", "mmol/L");
        addFact(sheet, "TREND", FactIdMappingRules.FID_GLUCOSE_DELTA, "-0.3", "mmol/L");
        EvidenceSet cur = build(plan(FactIdMappingRules.RF_GLUCOSE_CURRENT), sheet, false);
        assertTrue(cur.sufficientForAnswer());
        assertEquals("mmol/L", cur.entries().get(0).fact().unit());
        EvidenceSet trend = build(plan(FactIdMappingRules.RF_GLUCOSE_TREND), sheet, false);
        assertTrue(trend.sufficientForAnswer());
        assertEquals(FactDirection.DECREASE, trend.entries().stream()
                .filter(e -> FactIdMappingRules.FID_GLUCOSE_DELTA.equals(e.factId()))
                .findFirst()
                .orElseThrow()
                .direction());
    }

    @Test
    void goal_suffix_target_not_as_current_remaining_not_progressPct() {
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "GOALS", "goal.g1.progressPct", "40", "%");
        addFact(sheet, "GOALS", "goal.g1.target", "65", "kg");
        addFact(sheet, "GOALS", "goal.g1.remaining", "3", "kg");
        addFact(sheet, "GOALS", "goal.g1.current", "68", "kg");
        EvidenceSet progress = build(plan(FactIdMappingRules.RF_GOAL_PROGRESS), sheet, true);
        assertTrue(progress.sufficientForAnswer());
        assertTrue(progress.authorizedFactIds().contains("goal.g1.progressPct"));
        AuthorizedFact tgt =
                progress.entries().stream()
                        .filter(e -> "goal.g1.target".equals(e.factId()))
                        .findFirst()
                        .orElseThrow();
        assertEquals(FactIdMappingRules.SEMANTIC_OTHER, tgt.factSemantic());
        assertFalse(FactIdMappingRules.SEMANTIC_CURRENT_VALUE.equals(tgt.factSemantic()));

        EvidenceSet rem = build(plan(FactIdMappingRules.RF_GOAL_REMAINING), sheet, true);
        assertTrue(rem.sufficientForAnswer());
        assertEquals(Set.of("goal.g1.remaining"), rem.authorizedFactIds());
        assertFalse(rem.authorizedFactIds().contains("goal.g1.progressPct"));
    }

    @Test
    void plan_overview_done_total_taskTitle_not_completion() {
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "PLAN_TODAY", FactIdMappingRules.FID_PLAN_DONE, "2", null);
        addFact(sheet, "PLAN_TODAY", FactIdMappingRules.FID_PLAN_TOTAL, "5", null);
        addFact(sheet, "PLAN_TODAY", "plan.task.1", "散步30分钟", null);
        EvidenceSet set = build(plan(FactIdMappingRules.RF_PLAN_TODAY), sheet, true);
        assertTrue(set.sufficientForAnswer());
        assertEquals(
                Set.of(FactIdMappingRules.FID_PLAN_DONE, FactIdMappingRules.FID_PLAN_TOTAL),
                set.authorizedFactIds());
        assertFalse(set.authorizedFactIds().contains("plan.task.1"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("plan.task.1"));
    }

    @Test
    void sheet_has_bmi_and_insight_plan_only_weightDelta_noLeak() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_DELTA, "1", "kg");
        addFact(sheet, "TREND", "trend.BMI.latest", "22.5", "kg/m²");
        addFact(sheet, "INSIGHT", "insight.note", "BMI不错", null);
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_TREND_DELTA), sheet, false);
        assertTrue(set.sufficientForAnswer());
        assertTrue(set.authorizedFactIds().contains(FactIdMappingRules.FID_WEIGHT_DELTA));
        assertFalse(set.authorizedFactIds().contains("trend.BMI.latest"));
        assertFalse(set.authorizedFactIds().contains("insight.note"));
    }

    @Test
    void bp_trend_pending_mapping_not_sufficient() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", "trend.BLOOD_PRESSURE.delta", "5", "mmHg");
        addFact(sheet, "TREND", FactIdMappingRules.FID_BP_LATEST, "120/80", "mmHg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_BP_TREND), sheet, false);
        assertFalse(set.sufficientForAnswer());
        assertTrue(set.missingRequired().stream().anyMatch(m -> "PENDING_MAPPING".equals(m.reason())));
        assertTrue(set.authorizedFactIds().isEmpty());
    }

    @Test
    void bp_latest_literal_match_caseSensitive() {
        assertTrue(FactIdMappingRules.isExactAuthorizedFactId(FactIdMappingRules.FID_BP_LATEST));
        assertFalse(FactIdMappingRules.isExactAuthorizedFactId("trend.BLOOD_PRESSURE.latest"));
        assertFalse(FactIdMappingRules.isExactAuthorizedFactId("Trend.bp.latest"));
        assertFalse(FactIdMappingRules.isExactAuthorizedFactId("trend.bp.Latest"));

        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_BP_LATEST, "120/80", "mmHg");
        addFact(sheet, "TREND", "trend.BLOOD_PRESSURE.latest", "130/85", "mmHg");
        EvidenceSet set = build(plan(FactIdMappingRules.RF_BP_CURRENT), sheet, false);
        assertTrue(set.sufficientForAnswer());
        assertEquals(Set.of(FactIdMappingRules.FID_BP_LATEST), set.authorizedFactIds());
    }

    @Test
    void unregistered_factId_not_authorized() {
        assertFalse(FactIdMappingRules.isAuthorizedFactId("trend.WEIGHT.mystery"));
        assertFalse(FactIdMappingRules.isAuthorizedFactId("goal.x.unknownField"));
    }

    @Test
    void mixed_requiredOk_optionalMissing_stillSufficient() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_DELTA, "-1", "kg");
        // latest optional missing
        EvidenceSet set = build(plan(FactIdMappingRules.RF_WEIGHT_TREND_DELTA), sheet, false);
        assertTrue(set.sufficientForAnswer());
        assertEquals(EvidenceOverallStatus.MIXED, set.overallStatus());
        assertFalse(set.missingOptional().isEmpty());
        assertTrue(set.missingRequired().isEmpty());
        assertEquals(FactDirection.DECREASE, set.entries().get(0).direction());
    }

    @Test
    void turnContext_attach_identityMismatch_rejected() {
        openExec();
        PatientAssistantTurnContext.open("a1", "p1", "t1", "名", true, null, null);
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "GOALS", "goal.w1.current", "70", "kg");
        String execId = AgentExecutionContext.require().executionId();
        TurnIdentity wrong = new TurnIdentity("a1", "OTHER", "t1", execId);
        EvidenceSet set = EvidenceSetBuilder.build(
                plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, wrong, true, List.of());
        assertFalse(PatientAssistantTurnContext.require().attachEvidenceSet(set));
        assertNull(PatientAssistantTurnContext.require().evidenceSet());
    }

    @Test
    void turnContext_attach_ok_and_cleared_on_close() {
        openExec();
        PatientAssistantTurnContext.open("a1", "p1", "t1", "名", true, null, null);
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "GOALS", "goal.w1.current", "70", "kg");
        TurnIdentity id = PatientAssistantTurnContext.require().turnIdentity();
        assertTrue(id.isComplete());
        EvidenceSet set = EvidenceSetBuilder.build(
                plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, id, true, List.of());
        assertTrue(PatientAssistantTurnContext.require().attachEvidenceSet(set));
        assertNotNull(PatientAssistantTurnContext.require().requireEvidenceSetMatchingTurn());
        PatientAssistantTurnContext.close();
        assertNull(PatientAssistantTurnContext.current());
    }

    @Test
    void turnContext_attach_blankExecutionId_failClosed() {
        PatientAssistantTurnContext.open("a1", "p1", "t1", "名", true, null, null);
        // 无 AgentExecutionContext → turnIdentity.executionId 为空 → 不得挂载
        AssistantFactSheet sheet = careSheet();
        addFact(sheet, "GOALS", "goal.w1.current", "70", "kg");
        TurnIdentity incomplete = new TurnIdentity("a1", "p1", "t1", "");
        EvidenceSet set = EvidenceSetBuilder.build(
                plan(FactIdMappingRules.RF_WEIGHT_CURRENT), sheet, incomplete, true, List.of());
        assertFalse(PatientAssistantTurnContext.require().attachEvidenceSet(set));
    }

    @Test
    void turnContext_requireEvidenceSet_clears_on_identityDrift() {
        PatientAssistantTurnContext.open("a1", "p1", "t1", "名", false, null, null);
        // 手工挂一个身份不一致的 set（绕过 attach 校验）不可行；用 attach 拒绝已测。
        // 此处验证 clearEvidenceSet + close 路径
        PatientAssistantTurnContext.require().clearEvidenceSet();
        assertNull(PatientAssistantTurnContext.require().evidenceSet());
        PatientAssistantTurnContext.close();
        PatientAssistantTurnContext.close(); // 二次 close 不炸
    }

    @Test
    void blocking_queryFailure_queryFailed_notSufficient() {
        AssistantFactSheet sheet = freeSheet();
        addFact(sheet, "TREND", FactIdMappingRules.FID_WEIGHT_DELTA, "1", "kg");
        EvidenceSet set = EvidenceSetBuilder.build(
                plan(FactIdMappingRules.RF_WEIGHT_TREND_DELTA),
                sheet,
                idFree(),
                false,
                List.of(new QueryFailure("getVitalTrends", "UNKNOWN", "boom", true)));
        assertFalse(set.sufficientForAnswer());
        assertEquals(EvidenceOverallStatus.QUERY_FAILED, set.overallStatus());
    }

    @Test
    void noHealthGate_capabilities_sufficientWithoutFacts() {
        EvidenceSet set = build(plan(FactIdMappingRules.RF_CAPABILITIES), freeSheet(), false);
        assertFalse(set.requiresHealthFactGate());
        assertTrue(set.sufficientForAnswer());
    }

    // ---- helpers ----

    private static void openExec() {
        AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("p1")
                .hasImage(false)
                .sessionId("S-ev"));
    }

    private static EvidenceSet build(HealthDataRequirementPlan plan, AssistantFactSheet sheet, boolean inCare) {
        TurnIdentity id = inCare ? idCare() : idFree();
        return EvidenceSetBuilder.build(plan, sheet, id, inCare, List.of());
    }

    private static TurnIdentity idCare() {
        return new TurnIdentity("acc", "peo", "ten", "exec-1");
    }

    private static TurnIdentity idFree() {
        return new TurnIdentity("acc", "peo", "ten", "exec-1");
    }

    private static HealthDataRequirementPlan plan(String... requiredFacts) {
        return new HealthDataRequirementPlan(
                HealthIntentResult.unknown(false),
                List.of(requiredFacts),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false);
    }

    private static AssistantFactSheet careSheet() {
        AssistantFactSheet s = new AssistantFactSheet();
        s.setPeopleId("peo");
        s.setServiceMode("CARE");
        s.setAsOf(T0);
        return s;
    }

    private static AssistantFactSheet freeSheet() {
        AssistantFactSheet s = new AssistantFactSheet();
        s.setPeopleId("peo");
        s.setServiceMode("FREE");
        s.setAsOf(T0);
        return s;
    }

    private static void addFact(AssistantFactSheet sheet, String sliceCode, String factId, String value, String unit) {
        AssistantFactSheet.Slice slice =
                sheet.getSlices().stream()
                        .filter(x -> sliceCode.equals(x.getCode()))
                        .findFirst()
                        .orElseGet(() -> {
                            AssistantFactSheet.Slice n = new AssistantFactSheet.Slice();
                            n.setCode(sliceCode);
                            n.setStatus(AssistantConstants.STATUS_OK);
                            n.setAsOf(T0);
                            sheet.getSlices().add(n);
                            return n;
                        });
        slice.getFacts()
                .add(new EvidenceFact(factId, factId, value, unit, T0, "vital_record", "src1"));
    }
}
