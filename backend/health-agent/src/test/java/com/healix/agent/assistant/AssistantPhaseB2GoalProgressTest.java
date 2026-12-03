package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Phase 1-B · B2：体重进度派生事实追加（不覆盖 B1）。 */
class AssistantPhaseB2GoalProgressTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 2, 12, 0);

    @Test
    void targetWeight_loseAppendsProgress_preservingB1() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G-W1", 80, 75, "kg"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "plan-1", AS_OF);
        Set<String> b1Ids = factIds(slice);

        LatestValidWeightSelector.WeightReading reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "vital-1");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals("80", value(slice, "goal.G-W1.baseline"));
        assertEquals("75", value(slice, "goal.G-W1.target"));
        assertTrue(factIds(slice).containsAll(b1Ids));
        assertEquals("people_health_goal", sourceTable(slice, "goal.G-W1.baseline"));

        assertEquals("78", value(slice, "goal.G-W1.current"));
        assertEquals("LOSE", value(slice, "goal.G-W1.direction"));
        assertEquals("40", value(slice, "goal.G-W1.progressPct"));
        assertEquals("3", value(slice, "goal.G-W1.remaining"));
        assertEquals("false", value(slice, "goal.G-W1.reached"));
        assertFalse(factIds(slice).contains("goal.G-W1.drift"));
        assertEquals(GoalProgressCalculator.SOURCE_TABLE, sourceTable(slice, "goal.G-W1.progressPct"));
        assertTrue(sourceId(slice, "goal.G-W1.current").contains("vital-1"));
    }

    @Test
    void gainAndMaintainBranches() {
        ObjectNode hg = v9Root();
        ArrayNode items = hg.withArray("items");
        items.add(weightTarget("G-GAIN", 50, 55, "kg"));
        items.add(weightTarget("G-HOLD", 60, 60, "kg"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(52), AS_OF.minusHours(2), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals("GAIN", value(slice, "goal.G-GAIN.direction"));
        assertEquals("40", value(slice, "goal.G-GAIN.progressPct"));
        assertEquals("3", value(slice, "goal.G-GAIN.remaining"));

        // 同一 current 对维持目标：drift = |52-60| = 8.0
        assertEquals("MAINTAIN", value(slice, "goal.G-HOLD.direction"));
        assertEquals("8", value(slice, "goal.G-HOLD.drift"));
        assertEquals("52", value(slice, "goal.G-HOLD.current"));
        assertFalse(factIds(slice).contains("goal.G-HOLD.progressPct"));
        assertFalse(factIds(slice).contains("goal.G-HOLD.remaining"));
        // Phase 2-B：MAINTAIN 不得补写 reached（drift ≠ reached）
        assertFalse(factIds(slice).contains("goal.G-HOLD.reached"));
    }

    /** Phase 2-B：MAINTAIN 仅 current/currentAt/direction/drift，显式排除 progressPct/remaining/reached。 */
    @Test
    void maintain_writesDriftCurrentDirection_neverReachedPctRemaining() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G-M", 70, 70, "kg"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading = new LatestValidWeightSelector.WeightReading(
                new BigDecimal("71.2"), AS_OF.minusHours(1), "v-m");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals("MAINTAIN", value(slice, "goal.G-M.direction"));
        assertEquals("71.2", value(slice, "goal.G-M.current"));
        assertEquals("1.2", value(slice, "goal.G-M.drift"));
        assertTrue(factIds(slice).contains("goal.G-M.currentAt"));
        assertFalse(factIds(slice).contains("goal.G-M.progressPct"));
        assertFalse(factIds(slice).contains("goal.G-M.remaining"));
        assertFalse(factIds(slice).contains("goal.G-M.reached"));
    }

    @Test
    void rangeBehaviorPendingNonWeight_excluded() {
        ObjectNode hg = v9Root();
        ArrayNode items = hg.withArray("items");
        ObjectNode range = MAPPER.createObjectNode();
        range.put("goalId", "G-R");
        range.put("goalType", "OUTCOME");
        range.put("goalCategory", "WEIGHT");
        range.put("display", "RANGE");
        range.put("min", 58);
        range.put("max", 62);
        range.put("target", 60); // 有 target 也不得当 TARGET
        range.put("unit", "kg");
        items.add(range);

        ObjectNode behavior = MAPPER.createObjectNode();
        behavior.put("goalId", "G-B");
        behavior.put("goalType", "BEHAVIOR");
        behavior.put("goalCategory", "EXERCISE_HABIT");
        behavior.put("goalName", "步行");
        ObjectNode bs = behavior.putObject("behaviorSpec");
        bs.put("behaviorType", "EXERCISE_HABIT");
        items.add(behavior);

        ObjectNode pending = weightTarget("G-P", 90, 80, "kg");
        pending.put("pendingDoctorConfirm", true);
        items.add(pending);

        ObjectNode glucose = MAPPER.createObjectNode();
        glucose.put("goalId", "G-G");
        glucose.put("goalType", "OUTCOME");
        glucose.put("goalCategory", "BLOOD_GLUCOSE");
        glucose.put("display", "TARGET");
        glucose.put("baseline", 7);
        glucose.put("target", 6);
        glucose.put("unit", "mmol/L");
        items.add(glucose);

        items.add(weightTarget("G-W", 80, 75, "kg"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertFalse(factIds(slice).stream().anyMatch(id -> id.startsWith("goal.G-R.") && isProgressField(id)));
        assertFalse(factIds(slice).stream().anyMatch(id -> id.startsWith("goal.G-B.") && isProgressField(id)));
        assertFalse(factIds(slice).stream().anyMatch(id -> id.startsWith("goal.G-P.") && isProgressField(id)));
        assertFalse(factIds(slice).stream().anyMatch(id -> id.startsWith("goal.G-G.") && isProgressField(id)));
        assertEquals("40", value(slice, "goal.G-W.progressPct"));
    }

    @Test
    void missingCurrent_writesMissingNotZero() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G-W", 80, 75, "kg"));
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.empty(), AS_OF);

        assertEquals("近期没有体重记录", value(slice, "goal.G-W.missing"));
        assertFalse(factIds(slice).contains("goal.G-W.progressPct"));
        assertFalse(factIds(slice).contains("goal.G-W.remaining"));
    }

    @Test
    void missingBaseline() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalId", "G-NB");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("display", "TARGET");
        item.put("target", 75);
        item.put("unit", "kg");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals("缺少阶段基线", value(slice, "goal.G-NB.missing"));
        assertFalse(factIds(slice).contains("goal.G-NB.progressPct"));
    }

    @Test
    void needsDataStatus_missingBaselineMessage() {
        ObjectNode item = weightTarget("G-ND", 80, 75, "kg");
        item.put("valueStatus", "NEEDS_DATA");
        item.put("uiStatus", "NEEDS_BASELINE");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals("缺少阶段基线", value(slice, "goal.G-ND.missing"));
    }

    @Test
    void goalUnitJin_missingUnitMismatch() {
        ObjectNode item = weightTarget("G-J", 80, 75, "斤");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        assertEquals("单位不一致", value(slice, "goal.G-J.missing"));
    }

    @Test
    void stableFactId_usesGoalIdNotIndex() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("STABLE-ID", 80, 70, "kg"));
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(75), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        assertTrue(factIds(slice).contains("goal.STABLE-ID.progressPct"));
        assertFalse(factIds(slice).stream().anyMatch(id -> id.contains("goal.0.")));
    }

    @Test
    void matchKeyFallback_stableProgressId() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("display", "TARGET");
        item.put("baseline", 70);
        item.put("target", 65);
        item.put("unit", "kg");
        item.put("matchKey", "OUTCOME|WEIGHT");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(68), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        assertTrue(factIds(slice).contains("goal.OUTCOME|WEIGHT.progressPct"));
    }

    @Test
    void currentAtPresent_andB1Untouched() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G1", 80, 75, "kg"));
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        LocalDateTime recorded = AS_OF.minusDays(3).withHour(8).withMinute(0);
        var reading = new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(77), recorded, "vr-9");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        assertEquals(recorded.toString(), value(slice, "goal.G1.currentAt"));
        assertEquals("80", value(slice, "goal.G1.baseline"));
        assertNotNull(value(slice, "goal.G1.name"));
    }

    @Test
    void isEligibleWeightTarget_contract() {
        assertTrue(AssistantContextBuilder.isEligibleWeightTarget(weightTarget("a", 80, 70, "kg")));
        ObjectNode range = weightTarget("r", 80, 70, "kg");
        range.put("display", "RANGE");
        assertFalse(AssistantContextBuilder.isEligibleWeightTarget(range));
        ObjectNode pending = weightTarget("p", 80, 70, "kg");
        pending.put("pendingDoctorConfirm", true);
        assertFalse(AssistantContextBuilder.isEligibleWeightTarget(pending));
    }

    @Test
    void duplicateAppendSameFactId_doesNotDuplicate() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G-DUP", 80, 75, "kg"));
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        int afterFirst = countFact(slice, "goal.G-DUP.progressPct");
        assertEquals(1, afterFirst);
        // 再次追加同一派生事实：同 factId 不得重复
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        assertEquals(1, countFact(slice, "goal.G-DUP.progressPct"));
        assertEquals(1, countFact(slice, "goal.G-DUP.baseline"));
    }

    @Test
    void duplicateStableKey_skipsConflict_keepsOtherGoal() {
        ObjectNode hg = v9Root();
        ArrayNode items = hg.withArray("items");
        // 两个合格体重目标故意共用同一 matchKey（无 goalId）
        ObjectNode a = MAPPER.createObjectNode();
        a.put("goalType", "OUTCOME");
        a.put("goalCategory", "WEIGHT");
        a.put("display", "TARGET");
        a.put("baseline", 80);
        a.put("target", 75);
        a.put("unit", "kg");
        a.put("matchKey", "OUTCOME|WEIGHT");
        a.put("goalName", "体重A");
        ObjectNode b = a.deepCopy();
        b.put("goalName", "体重B");
        b.put("baseline", 90);
        b.put("target", 80);
        ObjectNode other = weightTarget("G-OTHER", 50, 55, "kg");
        items.add(a).add(b).add(other);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        Set<String> b1Ids = factIds(slice);
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);

        // 冲突 key 仅首个进入进度；不得出现两条 progressPct
        assertEquals(1, countFact(slice, "goal.OUTCOME|WEIGHT.progressPct"));
        // 首个目标 B=80 T=75 C=78 → 40
        assertEquals("40", value(slice, "goal.OUTCOME|WEIGHT.progressPct"));
        // 其他目标仍正常（增重）
        assertEquals("GAIN", value(slice, "goal.G-OTHER.direction"));
        assertTrue(factIds(slice).containsAll(b1Ids));
    }

    @Test
    void b1FactsNotOverwrittenByDerivedGuard() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G1", 80, 75, "kg"));
        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);
        assertEquals("people_health_goal", sourceTable(slice, "goal.G1.baseline"));
        assertEquals("80", value(slice, "goal.G1.baseline"));
        var reading =
                new LatestValidWeightSelector.WeightReading(BigDecimal.valueOf(78), AS_OF.minusDays(1), "v");
        AssistantContextBuilder.appendWeightGoalProgressFacts(slice, hg, Optional.of(reading), AS_OF);
        // B1 baseline 仍唯一且来源不变
        assertEquals(1, countFact(slice, "goal.G1.baseline"));
        assertEquals("people_health_goal", sourceTable(slice, "goal.G1.baseline"));
        assertEquals("80", value(slice, "goal.G1.baseline"));
    }

    private static int countFact(AssistantFactSheet.Slice slice, String factId) {
        return (int) slice.getFacts().stream().filter(f -> factId.equals(f.factId())).count();
    }

    private static boolean isProgressField(String factId) {
        return factId.endsWith(".progressPct")
                || factId.endsWith(".remaining")
                || factId.endsWith(".drift")
                || factId.endsWith(".reached")
                || factId.endsWith(".direction")
                || factId.endsWith(".current")
                || factId.endsWith(".currentAt")
                || factId.endsWith(".missing");
    }

    private static ObjectNode v9Root() {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("schema", 9);
        return n;
    }

    private static ObjectNode weightTarget(String id, double baseline, double target, String unit) {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalId", id);
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("goalName", "体重");
        item.put("display", "TARGET");
        item.put("baseline", baseline);
        item.put("target", target);
        item.put("unit", unit);
        ObjectNode spec = item.putObject("metricSpec");
        spec.put("display", "TARGET");
        spec.put("baselineValue", baseline);
        spec.put("targetValue", target);
        spec.put("unit", unit);
        return item;
    }

    private static AssistantFactSheet.Slice newSlice() {
        AssistantFactSheet.Slice s = new AssistantFactSheet.Slice();
        s.setCode("GOALS");
        s.setAsOf(AS_OF);
        s.setFacts(new java.util.ArrayList<>());
        return s;
    }

    private static Set<String> factIds(AssistantFactSheet.Slice slice) {
        return slice.getFacts().stream()
                .map(EvidenceFact::factId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String value(AssistantFactSheet.Slice slice, String factId) {
        List<EvidenceFact> hits =
                slice.getFacts().stream().filter(f -> factId.equals(f.factId())).toList();
        assertEquals(1, hits.size(), "expected one fact " + factId + " in " + factIds(slice));
        return hits.get(0).value();
    }

    private static String sourceTable(AssistantFactSheet.Slice slice, String factId) {
        return slice.getFacts().stream()
                .filter(f -> factId.equals(f.factId()))
                .findFirst()
                .orElseThrow()
                .sourceTable();
    }

    private static String sourceId(AssistantFactSheet.Slice slice, String factId) {
        return slice.getFacts().stream()
                .filter(f -> factId.equals(f.factId()))
                .findFirst()
                .orElseThrow()
                .sourceId();
    }
}
