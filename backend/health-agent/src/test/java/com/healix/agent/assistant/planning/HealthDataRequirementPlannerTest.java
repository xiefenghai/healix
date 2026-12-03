package com.healix.agent.assistant.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class HealthDataRequirementPlannerTest {

    @Test
    void care_weightTrend() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightTrend(), true);
        assertEquals(List.of("WEIGHT_TREND_DELTA"), plan.requiredFacts());
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS), plan.requiredTools());
        assertEquals(plan.requiredTools(), plan.prefetchTools());
        assertTrue(plan.unsupportedRequirements().isEmpty());
        assertTrue(plan.freeCareHints().isEmpty());
    }

    @Test
    void care_weightDirection_sameToolAsTrend() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightDirection(), true);
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS), plan.requiredTools());
    }

    @Test
    void care_goalProgress() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.goalRemaining(), true);
        assertTrue(plan.requiredFacts().contains("GOAL_REMAINING"));
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS), plan.requiredTools());
    }

    @Test
    void care_composite_dedupesVitalTrends() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightBpTrend(), true);
        assertEquals(2, plan.requiredFacts().size());
        assertTrue(plan.requiredFacts().contains("WEIGHT_TREND_DELTA"));
        assertTrue(plan.requiredFacts().contains("BP_TREND"));
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS), plan.requiredTools());
    }

    @Test
    void care_trendAndGoal_twoToolsStableOrder() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.trendAndGoalProgress(), true);
        assertEquals(
                List.of(
                        HealthDataRequirementPlanner.TOOL_VITAL_TRENDS,
                        HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS),
                plan.requiredTools());
        assertEquals(plan.requiredTools(), plan.prefetchTools());
    }

    @Test
    void free_trend_okWithoutPlan() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.bpTrend(), false);
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS), plan.requiredTools());
        assertTrue(plan.freeCareHints().isEmpty());
    }

    @Test
    void free_planToday_skipsPlanTool() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.planToday(), false);
        assertFalse(plan.requiredTools().contains(HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS));
        assertTrue(plan.prefetchTools().isEmpty());
        assertTrue(plan.freeCareHints().contains("FREE_SKIP_PLAN"));
        assertTrue(plan.unsupportedRequirements().contains("PLAN_AND_GOALS_REQUIRES_CARE"));
    }

    @Test
    void care_planToday_includesPlanTool() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.planToday(), true);
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS), plan.requiredTools());
        assertTrue(plan.freeCareHints().isEmpty());
    }

    @Test
    void unsupportedDiet_notDisguisedAsSupported() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.dietUnsupported(), true);
        assertTrue(plan.requiredTools().isEmpty());
        assertTrue(plan.unsupportedRequirements().contains("DIET_DETAIL"));
    }

    @Test
    void currentValue_notPlannedAsTrend() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightCurrent(), true);
        assertFalse(plan.requiredTools().contains(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS));
        assertTrue(plan.requiredTools().contains(HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS));
    }

    @Test
    void free_currentValue_prefetchesVitalTrends() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.weightCurrent(), false);
        assertEquals(List.of(HealthDataRequirementPlanner.TOOL_VITAL_TRENDS), plan.requiredTools());
        assertEquals(plan.requiredTools(), plan.prefetchTools());
        assertTrue(plan.freeCareHints().contains("FREE_SKIP_PLAN"));
        assertTrue(plan.freeCareHints().contains("FREE_CURRENT_VIA_TREND_LATEST"));
        assertFalse(plan.unsupportedRequirements().contains("PLAN_AND_GOALS_REQUIRES_CARE"));
        assertFalse(plan.clarificationRequired());
    }

    @Test
    void unknown_emptyPrefetch() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.vague(), true);
        assertTrue(plan.prefetchTools().isEmpty());
        assertTrue(plan.clarificationRequired());
    }

    @Test
    void free_userClaimInCare_stillSkipsPlan() {
        HealthDataRequirementPlan plan =
                HealthDataRequirementPlanner.plan(HealthUnderstandingFixtures.planToday(), false);
        assertFalse(plan.requiredTools().contains(HealthDataRequirementPlanner.TOOL_PLAN_AND_GOALS));
    }
}
