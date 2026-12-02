package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.assistant.dto.EvidenceFact;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** AD-FACT-01 R10-Lite：Requirement 字段级接地（含第一轮缺陷修复）。 */
class AssistantReplyGuardRequirementTest {

    private AssistantReplyGuard guard;
    private AssistantFactSheet emptySheet;

    @BeforeEach
    void setUp() {
        SafetyValidator safety = mock(SafetyValidator.class);
        when(safety.validate(any(), any(), anyString())).thenAnswer(inv -> inv.getArgument(2));
        guard = new AssistantReplyGuard(safety);
        emptySheet = new AssistantFactSheet();
    }

    @Test
    void progressPct60_answer60_pass() {
        var contrib = contrib(fact("goal.G1.progressPct", "60", "%"), fact("goal.G1.remaining", "5", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你的减重目标完成了60%。", emptySheet, AnswerRequirement.GOAL_PROGRESS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void remaining5_askProgress_answer5pct_fail() {
        var contrib = contrib(fact("goal.G1.progressPct", "60", "%"), fact("goal.G1.remaining", "5", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你的目标完成了5%。", emptySheet, AnswerRequirement.GOAL_PROGRESS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void progress60_askRemaining_answer60kg_fail() {
        var contrib = contrib(fact("goal.G1.progressPct", "60", "%"), fact("goal.G1.remaining", "5", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "还差60公斤。", emptySheet, AnswerRequirement.GOAL_REMAINING, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void remaining5_askRemaining_answer5_pass() {
        var contrib = contrib(fact("goal.G1.remaining", "5", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "还差5公斤。", emptySheet, AnswerRequirement.GOAL_REMAINING, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void status_reachedTrue_claimAchieved_pass() {
        var contrib = contrib(fact("goal.G1.reached", "true", null));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你已经达标了。", emptySheet, AnswerRequirement.STATUS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void status_reachedTrue_claimNotAchieved_fail() {
        var contrib = contrib(fact("goal.G1.reached", "true", null));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你尚未达标。", emptySheet, AnswerRequirement.STATUS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void status_reachedFalse_claimNotAchieved_pass() {
        var contrib = contrib(fact("goal.G1.reached", "false", null));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你尚未达标。", emptySheet, AnswerRequirement.STATUS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void status_reachedFalse_claimAchieved_fail() {
        var contrib = contrib(fact("goal.G1.reached", "false", null));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你已经达标了。", emptySheet, AnswerRequirement.STATUS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void noReached_claimAchieved_fail() {
        var contrib = contrib(fact("goal.G1.current", "75", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你已经达标了。", emptySheet, AnswerRequirement.STATUS, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void trendWithDelta_near7Days_drop2_pass() {
        var contrib = contrib(fact("trend.WEIGHT.delta", "-2", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "近7天体重下降了2kg。", emptySheet, AnswerRequirement.TREND, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void trendWithDelta_near7Days_drop14_fail() {
        var contrib = contrib(fact("trend.WEIGHT.delta", "-2", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "近7天下降了14公斤。", emptySheet, AnswerRequirement.TREND, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void trendOnlyLatest_fail() {
        var contrib = contrib(fact("trend.WEIGHT.latest", "75", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "体重变化了75kg。", emptySheet, AnswerRequirement.TREND, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void numberOnlyInSheetNotContribution_fail() {
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice s = new AssistantFactSheet.Slice();
        s.setCode("GOALS");
        s.getFacts().add(fact("goal.G1.progressPct", "60", "%"));
        sheet.getSlices().add(s);
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "完成了60%。", sheet, AnswerRequirement.GOAL_PROGRESS, List.of());
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void currentValue_goalCurrent_pass() {
        var contrib = contrib(fact("goal.G1.current", "75", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你现在体重是75kg。", emptySheet, AnswerRequirement.CURRENT_VALUE, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void currentValue_trendBmiLatest_fail() {
        var contrib = contrib(fact("trend.BMI.latest", "75", null));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你现在体重是75。", emptySheet, AnswerRequirement.CURRENT_VALUE, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void currentValue_trendWeightLatest_fail() {
        var contrib = contrib(fact("trend.WEIGHT.latest", "75", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你现在体重是75kg。", emptySheet, AnswerRequirement.CURRENT_VALUE, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void unknownWithNumber_fail() {
        var contrib = contrib(fact("goal.G1.current", "75", "kg"));
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "你大概75公斤吧。", emptySheet, AnswerRequirement.UNKNOWN, List.of(contrib));
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
    }

    @Test
    void unknownNoNumber_pass() {
        AssistantReplyGuard.Result r = guard.validate(
                "t", "p", "可以换个问法，我结合记录再看。", emptySheet, AnswerRequirement.UNKNOWN, List.of());
        assertEquals(AssistantReplyGuard.Outcome.OK, r.outcome());
    }

    @Test
    void alwaysOkDoesNotBypassFieldMismatch() {
        var contrib = contrib(fact("goal.G1.remaining", "5", "kg"), fact("goal.G1.progressPct", "60", "%"));
        assertFalse(guard.groundingOkForRequirement(
                "完成了5%。", AnswerRequirement.GOAL_PROGRESS, List.of(contrib)));
    }

    @Test
    void allowedFactIdMapping() {
        assertTrue(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.GOAL_PROGRESS, "goal.G1.progressPct"));
        assertFalse(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.GOAL_PROGRESS, "goal.G1.remaining"));
        assertTrue(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.TREND, "trend.WEIGHT.delta"));
        assertFalse(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.TREND, "trend.WEIGHT.latest"));
        assertTrue(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.CURRENT_VALUE, "goal.G1.current"));
        assertFalse(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.CURRENT_VALUE, "trend.WEIGHT.latest"));
        assertFalse(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.CURRENT_VALUE, "trend.BMI.latest"));
        assertFalse(AssistantReplyGuard.isAllowedFactId(AnswerRequirement.CURRENT_VALUE, "goal.G1.progressPct"));
    }

    @Test
    void durationDaysFragment_skipsWindowNumberOnly() {
        assertTrue(AssistantReplyGuard.isDurationDaysFragment("近7天下降了2", 2)); // after "7"
        assertFalse(AssistantReplyGuard.isDurationDaysFragment("下降了14公斤", 5)); // after "14" → 公
    }

    private static ToolCallFactContribution contrib(EvidenceFact... facts) {
        List<String> ids = java.util.Arrays.stream(facts).map(EvidenceFact::factId).toList();
        return new ToolCallFactContribution("c1", "getPlanAndGoals", List.of("GOALS"), ids, List.of(facts), true);
    }

    private static EvidenceFact fact(String id, String value, String unit) {
        return new EvidenceFact(id, id, value, unit, LocalDateTime.now(), "test", "src");
    }
}
