package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.core.assistant.dto.EvidenceFact;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * AD-FACT-01 Round 2：Theme × Requirement 闸门（证明集合 = build 最终集合）。
 */
class GroundingFallbackFactsRequirementGateTest {

    @Test
    void match_goalProgress_weightTheme_allowsBuild() {
        EvidenceFact cat = fact("goal.G1.category", "目标类目", "WEIGHT");
        EvidenceFact pct = fact("goal.G1.progressPct", "进度", "40");
        List<ToolCallFactContribution> contribs = List.of(ok("c1", "getPlanAndGoals", cat, pct));

        assertTrue(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", "GOAL"));
        String text = GroundingFallbackFacts.build(contribs, "减重目标完成多少了", "GOAL");
        assertNotNull(text);
        assertTrue(text.contains("40"));
    }

    @Test
    void mismatch_goalProgress_withOnlyRemaining_cannotProve() {
        EvidenceFact cat = fact("goal.G1.category", "目标类目", "WEIGHT");
        EvidenceFact rem = fact("goal.G1.remaining", "还差", "5");
        List<ToolCallFactContribution> contribs = List.of(ok("c1", "getPlanAndGoals", cat, rem));

        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));
    }

    @Test
    void unknownAndNull_neverProve() {
        EvidenceFact w = fact("trend.WEIGHT.latest", "体重", "70");
        List<ToolCallFactContribution> contribs = List.of(ok("c1", "getVitalTrends", w));

        assertEquals(GroundingFallbackFacts.Theme.WEIGHT, GroundingFallbackFacts.resolveTheme("体重怎么样", null));
        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.UNKNOWN, contribs, "体重怎么样", null));
        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(null, contribs, "体重怎么样", null));
    }

    @Test
    void missingRequiredField_cannotUseUnrelatedFacts() {
        EvidenceFact latest = fact("trend.WEIGHT.latest", "体重", "70");
        List<ToolCallFactContribution> contribs = List.of(ok("c1", "getVitalTrends", latest));

        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));
        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.CURRENT_VALUE, contribs, "现在体重多少", null));
    }

    @Test
    void mixedExclusiveFields_inFinalSet_cannotProve() {
        // 最终 6 条内同时含 progressPct + remaining（均进入截断窗口）
        EvidenceFact cat = fact("goal.G1.category", "目标类目", "WEIGHT");
        EvidenceFact pct = fact("goal.G1.progressPct", "进度", "40");
        EvidenceFact rem = fact("goal.G1.remaining", "还差", "5");
        EvidenceFact name = fact("goal.G1.name", "名称", "减重");
        EvidenceFact baseline = fact("goal.G1.baseline", "基线", "80");
        EvidenceFact target = fact("goal.G1.target", "目标", "70");
        List<ToolCallFactContribution> contribs =
                List.of(ok("c1", "getPlanAndGoals", cat, pct, rem, name, baseline, target));

        List<String> finalIds = GroundingFallbackFacts.collectFinalFacts(
                        contribs, "减重目标完成多少了", null)
                .stream()
                .map(EvidenceFact::factId)
                .collect(Collectors.toList());
        assertTrue(finalIds.contains("goal.G1.progressPct"));
        assertTrue(finalIds.contains("goal.G1.remaining"));

        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));
    }

    @Test
    void requiredFieldTruncatedOut_cannotProve() {
        // 正式 factId 排序下 progressPct 落在第 7 位，截断后不在最终集合
        List<EvidenceFact> many = weightGoalFactsWithProgressPctTruncatedOut();
        List<ToolCallFactContribution> contribs =
                List.of(ok("c1", "getPlanAndGoals", many.toArray(EvidenceFact[]::new)));

        List<String> finalIds = GroundingFallbackFacts.collectFinalFacts(
                        contribs, "减重目标完成多少了", null)
                .stream()
                .map(EvidenceFact::factId)
                .collect(Collectors.toList());
        assertEquals(GroundingFallbackFacts.MAX_FACTS, finalIds.size());
        assertFalse(finalIds.contains("goal.G1.progressPct"), "截断后不得含 progressPct：" + finalIds);

        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));

        GroundingFallbackFacts.enableBuildCallProbeForTest();
        try {
            // 单元路径不经 Facade；此处仅确认 canProve 为假时调用方不应依赖 build 结果
            assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                    AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));
        } finally {
            GroundingFallbackFacts.clearBuildCallProbeForTest();
        }
    }

    @Test
    void requiredFieldRetainedInFinalSix_allowsBuild_andTextContainsValue() {
        // 正式排序下 progressPct 保留在最终 6 条内
        List<EvidenceFact> many = weightGoalFactsWithProgressPctRetained();
        List<ToolCallFactContribution> contribs =
                List.of(ok("c1", "getPlanAndGoals", many.toArray(EvidenceFact[]::new)));

        List<String> finalIds = GroundingFallbackFacts.collectFinalFacts(
                        contribs, "减重目标完成多少了", null)
                .stream()
                .map(EvidenceFact::factId)
                .collect(Collectors.toList());
        assertEquals(GroundingFallbackFacts.MAX_FACTS, finalIds.size());
        assertTrue(finalIds.contains("goal.G1.progressPct"), "最终集合须含 progressPct：" + finalIds);

        assertTrue(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS, contribs, "减重目标完成多少了", null));
        String text = GroundingFallbackFacts.build(contribs, "减重目标完成多少了", null);
        assertNotNull(text);
        assertTrue(text.contains("40"));
        long bullets = text.lines().filter(l -> l.startsWith("·")).count();
        assertEquals(GroundingFallbackFacts.MAX_FACTS, bullets);
    }

    @Test
    void maxSixAndSortUnchanged_sameAsCollectFinalFacts() {
        List<EvidenceFact> many = weightGoalFactsWithProgressPctTruncatedOut();
        List<ToolCallFactContribution> contribs =
                List.of(ok("c1", "getPlanAndGoals", many.toArray(EvidenceFact[]::new)));
        List<String> fromHelper = GroundingFallbackFacts.collectFinalFacts(
                        contribs, "减重目标完成多少了", null)
                .stream()
                .map(EvidenceFact::factId)
                .collect(Collectors.toList());
        // 与历史规则一致：factId 字典序前 6
        List<String> expected =
                List.of(
                        "goal.G1.baseline",
                        "goal.G1.category",
                        "goal.G1.direction",
                        "goal.G1.display",
                        "goal.G1.goalType",
                        "goal.G1.name");
        assertEquals(expected, fromHelper);
    }

    @Test
    void onlySuccessfulContributions_count() {
        EvidenceFact cat = fact("goal.G1.category", "目标类目", "WEIGHT");
        EvidenceFact pct = fact("goal.G1.progressPct", "进度", "40");
        ToolCallFactContribution failed = new ToolCallFactContribution(
                "c-fail",
                "getPlanAndGoals",
                List.of("GOALS"),
                List.of(pct.factId()),
                List.of(pct),
                false);
        ToolCallFactContribution okOnlyCat = ok("c-ok", "getPlanAndGoals", cat);

        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS,
                List.of(failed, okOnlyCat),
                "减重目标完成多少了",
                null));
    }

    @Test
    void trendRequirement_needsDelta_notLatest() {
        EvidenceFact latest = fact("trend.WEIGHT.latest", "体重", "70");
        EvidenceFact delta = fact("trend.WEIGHT.delta", "变化", "-1.2");
        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.TREND,
                List.of(ok("c1", "getVitalTrends", latest)),
                "最近体重有什么变化",
                null));
        assertTrue(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.TREND,
                List.of(ok("c1", "getVitalTrends", latest, delta)),
                "最近体重有什么变化",
                null));
    }

    @Test
    void serviceTheme_cannotSupportGoalProgress() {
        EvidenceFact inCare = fact("service.inCare", "在管", "true");
        assertFalse(GroundingFallbackFacts.canProveRequirementMatch(
                AnswerRequirement.GOAL_PROGRESS,
                List.of(ok("c1", "getServiceMode", inCare)),
                "减重目标完成多少了",
                null));
    }

    /** progressPct 字典序第 7；截断后不在最终 6 条。不改排序规则。 */
    private static List<EvidenceFact> weightGoalFactsWithProgressPctTruncatedOut() {
        List<EvidenceFact> many = new ArrayList<>();
        many.add(fact("goal.G1.category", "目标类目", "WEIGHT"));
        many.add(fact("goal.G1.progressPct", "进度", "40"));
        many.add(fact("goal.G1.name", "名称", "减重"));
        many.add(fact("goal.G1.baseline", "基线", "80"));
        many.add(fact("goal.G1.target", "目标", "70"));
        many.add(fact("goal.G1.unit", "单位", "kg"));
        many.add(fact("goal.G1.goalType", "类型", "OUTCOME"));
        many.add(fact("goal.G1.display", "展示", "减重目标"));
        many.add(fact("goal.G1.direction", "方向", "DOWN"));
        return many;
    }

    /** 仅 6 条且含 progressPct（正式排序下全部保留）。 */
    private static List<EvidenceFact> weightGoalFactsWithProgressPctRetained() {
        List<EvidenceFact> many = new ArrayList<>();
        many.add(fact("goal.G1.category", "目标类目", "WEIGHT"));
        many.add(fact("goal.G1.progressPct", "进度", "40"));
        many.add(fact("goal.G1.name", "名称", "减重"));
        many.add(fact("goal.G1.baseline", "基线", "80"));
        many.add(fact("goal.G1.target", "目标", "70"));
        many.add(fact("goal.G1.unit", "单位", "kg"));
        return many;
    }

    private static EvidenceFact fact(String id, String label, String value) {
        return new EvidenceFact(id, label, value, null, null, null, null);
    }

    private static ToolCallFactContribution ok(String callId, String tool, EvidenceFact... facts) {
        List<String> ids = new ArrayList<>();
        List<EvidenceFact> list = new ArrayList<>();
        for (EvidenceFact f : facts) {
            ids.add(f.factId());
            list.add(f);
        }
        List<String> slices =
                switch (tool) {
                    case "getVitalTrends" -> List.of("TREND");
                    case "getPlanAndGoals" -> List.of("GOALS", "PLAN_TODAY");
                    case "getServiceMode" -> List.of("SERVICE");
                    default -> List.of();
                };
        return new ToolCallFactContribution(callId, tool, slices, ids, list, true);
    }
}
