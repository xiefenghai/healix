package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.List;
import org.junit.jupiter.api.Test;

class GroundingFallbackFactsTest {

    @Test
    void theme_weightVsSleepAndUnknown() {
        assertEquals(GroundingFallbackFacts.Theme.WEIGHT, GroundingFallbackFacts.resolveTheme("我的体重进度怎样", null));
        assertEquals(GroundingFallbackFacts.Theme.SLEEP, GroundingFallbackFacts.resolveTheme("最近睡眠如何", null));
        assertEquals(GroundingFallbackFacts.Theme.HBA1C, GroundingFallbackFacts.resolveTheme("糖化血红蛋白怎样", null));
        assertEquals(GroundingFallbackFacts.Theme.WAIST, GroundingFallbackFacts.resolveTheme("腰围有没有变化", null));
        assertEquals(GroundingFallbackFacts.Theme.UNKNOWN, GroundingFallbackFacts.resolveTheme("最近指标怎么样", "STATUS"));
        assertEquals(GroundingFallbackFacts.Theme.UNKNOWN, GroundingFallbackFacts.resolveTheme("体重和血压都怎样", null));
    }

    @Test
    void theme_compositeAndBoundaries_b31() {
        assertEquals(
                GroundingFallbackFacts.Theme.UNKNOWN,
                GroundingFallbackFacts.resolveTheme("我的体重和心率怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.UNKNOWN,
                GroundingFallbackFacts.resolveTheme("我的体重和血压怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.UNKNOWN,
                GroundingFallbackFacts.resolveTheme("最近血糖和睡眠情况如何", null));
        assertEquals(
                GroundingFallbackFacts.Theme.WEIGHT, GroundingFallbackFacts.resolveTheme("我的体重怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.GOALS_GENERIC,
                GroundingFallbackFacts.resolveTheme("我的健康目标整体怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.WEIGHT,
                GroundingFallbackFacts.resolveTheme("我的体重管理目标怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.HBA1C,
                GroundingFallbackFacts.resolveTheme("我的糖化血红蛋白怎么样", null));
        assertEquals(
                GroundingFallbackFacts.Theme.WAIST, GroundingFallbackFacts.resolveTheme("我的腰围怎么样", null));
        // 仅未建模 → UNKNOWN
        assertEquals(
                GroundingFallbackFacts.Theme.UNKNOWN, GroundingFallbackFacts.resolveTheme("我的心率怎么样", null));
    }

    @Test
    void composite_weightAndHeartRate_buildNull_goesP13Path() {
        EvidenceFact w = fact("trend.WEIGHT.latest", "体重", "70");
        assertNull(GroundingFallbackFacts.build(
                List.of(contrib("c1", "getVitalTrends", w)), "我的体重和心率怎么样", null));
    }

    @Test
    void hba1cMustNotFallIntoGoalsGeneric() {
        assertEquals(GroundingFallbackFacts.Theme.HBA1C, GroundingFallbackFacts.resolveTheme("糖化目标进度", "GOAL"));
        EvidenceFact weightGoalCat = fact("goal.G1.category", "目标类目", "WEIGHT");
        EvidenceFact weightPct = fact("goal.G1.progressPct", "进度", "40");
        String text = GroundingFallbackFacts.build(
                List.of(contrib("c1", "getPlanAndGoals", weightGoalCat, weightPct)),
                "糖化血红蛋白怎样",
                "GOAL");
        assertNull(text);
    }

    @Test
    void askWeight_onlySleep_returnsNull_P13path() {
        EvidenceFact sleep = fact("trend.SLEEP.latest", "睡眠", "7");
        assertNull(GroundingFallbackFacts.build(
                List.of(contrib("c1", "getVitalTrends", sleep)), "我的体重怎么样", null));
    }

    @Test
    void askWeight_onlyBp_returnsNull() {
        EvidenceFact bp = fact("trend.bp.latest", "血压", "120/80");
        assertNull(GroundingFallbackFacts.build(
                List.of(contrib("c1", "getVitalTrends", bp)), "体重进度", null));
    }

    @Test
    void askWeight_weightAndBp_onlyListsWeight() {
        EvidenceFact w = fact("trend.WEIGHT.latest", "体重", "70");
        EvidenceFact bp = fact("trend.bp.latest", "血压", "120/80");
        String text = GroundingFallbackFacts.build(
                List.of(contrib("c1", "getVitalTrends", w, bp)), "体重最近怎样", null);
        assertTrue(text.contains("70"));
        assertFalse(text.contains("120/80"));
    }

    @Test
    void askSleep_onlyWeight_returnsNull() {
        EvidenceFact w = fact("trend.WEIGHT.latest", "体重", "70");
        assertNull(GroundingFallbackFacts.build(
                List.of(contrib("c1", "getVitalTrends", w)), "睡眠怎样", null));
    }

    @Test
    void goalsMultiCategory_onlyMatchingKey() {
        EvidenceFact cW = fact("goal.W1.category", "目标类目", "WEIGHT");
        EvidenceFact pW = fact("goal.W1.progressPct", "进度", "40");
        EvidenceFact cG = fact("goal.G1.category", "目标类目", "BLOOD_GLUCOSE");
        EvidenceFact pG = fact("goal.G1.progressPct", "进度", "10");
        String text = GroundingFallbackFacts.build(
                List.of(contrib("c1", "getPlanAndGoals", cW, pW, cG, pG)), "体重目标进度", null);
        assertTrue(text.contains("40"));
        assertFalse(text.contains("10"));
    }

    @Test
    void missingAndPendingExcluded() {
        EvidenceFact cat = fact("goal.W1.category", "目标类目", "WEIGHT");
        EvidenceFact pct = fact("goal.W1.progressPct", "进度", "40");
        EvidenceFact missing = fact("goal.W1.missing", "进度缺失原因", "近期没有体重记录");
        EvidenceFact pending = fact("goal.W1.pending", "目标确认状态", "PENDING_DOCTOR");
        String text = GroundingFallbackFacts.build(
                List.of(contrib("c1", "getPlanAndGoals", cat, pct, missing, pending)), "体重进度", null);
        assertTrue(text.contains("40"));
        assertFalse(text.contains("近期没有"));
        assertFalse(text.contains("PENDING_DOCTOR"));
    }

    @Test
    void brokenInvariant_skippedEntireContribution() {
        ToolCallFactContribution bad = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of("trend.WEIGHT.latest", "trend.bp.latest"),
                List.of(fact("trend.WEIGHT.latest", "体重", "70")),
                true);
        assertNull(GroundingFallbackFacts.build(List.of(bad), "体重怎样", null));
    }

    @Test
    void firstSuccessSecondMissing_usesFirstCallOnlyViaSeparateContributions() {
        EvidenceFact w1 = fact("trend.WEIGHT.latest", "体重", "70");
        ToolCallFactContribution ok = contrib("c1", "getVitalTrends", w1);
        // 第二次失败：无贡献登记。选择器只有 c1
        String text = GroundingFallbackFacts.build(List.of(ok), "体重怎样", null);
        assertTrue(text.contains("70"));
    }

    @Test
    void tryBuildContribution_fromBuilt_respectsWhitelist() {
        AssistantFactSheet built = new AssistantFactSheet();
        AssistantFactSheet.Slice trend = new AssistantFactSheet.Slice();
        trend.setCode("TREND");
        trend.setStatus(AssistantConstants.STATUS_OK);
        trend.getFacts().add(fact("trend.WEIGHT.latest", "体重", "71"));
        AssistantFactSheet.Slice goals = new AssistantFactSheet.Slice();
        goals.setCode("GOALS");
        goals.setStatus(AssistantConstants.STATUS_OK);
        goals.getFacts().add(fact("goal.W1.category", "目标类目", "WEIGHT"));
        built.getSlices().add(trend);
        built.getSlices().add(goals);

        ToolCallFactContribution c = GroundingFallbackFacts.tryBuildContribution(
                "c1", "getVitalTrends", GroundingFallbackFacts.allowedSliceCodesForTool("getVitalTrends"), built);
        assertEquals(1, c.factIds().size());
        assertEquals("trend.WEIGHT.latest", c.factIds().get(0));
        assertEquals(c.factIds().get(0), c.contributedFacts().get(0).factId());
    }

    @Test
    void parseGoalStableKey() {
        String[] parts = GroundingFallbackFacts.parseGoalFactId("goal.OUTCOME|WEIGHT.progressPct");
        assertEquals("OUTCOME|WEIGHT", parts[0]);
        assertEquals("progressPct", parts[1]);
    }

    @Test
    void maxSixFacts() {
        EvidenceFact[] many = new EvidenceFact[8];
        for (int i = 0; i < 8; i++) {
            many[i] = fact("trend.WEIGHT.f" + i, "体重" + i, String.valueOf(70 + i));
        }
        String text = GroundingFallbackFacts.build(List.of(contrib("c1", "getVitalTrends", many)), "体重", null);
        long bullets = text.lines().filter(l -> l.startsWith("·")).count();
        assertEquals(6, bullets);
    }

    private static EvidenceFact fact(String id, String label, String value) {
        return new EvidenceFact(id, label, value, null, null, null, null);
    }

    private static ToolCallFactContribution contrib(String callId, String tool, EvidenceFact... facts) {
        List<String> ids = java.util.Arrays.stream(facts).map(EvidenceFact::factId).toList();
        return new ToolCallFactContribution(
                callId, tool, GroundingFallbackFacts.allowedSliceCodesForTool(tool), ids, List.of(facts), true);
    }
}
