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
import java.time.LocalDateTime;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Phase 1-B · B1：V9 healthGoals → GOALS 原始事实（不算进度）。 */
class AssistantPhaseB1GoalFactsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 2, 12, 0);

    @Test
    void readsV9ObjectItems_notTopLevelArray() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(weightTarget("G-W1", 80, 75, "kg"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "plan-1", AS_OF);

        assertEquals(AssistantConstants.STATUS_OK, slice.getStatus());
        assertTrue(factIds(slice).contains("goal.G-W1.baseline"));
        assertTrue(factIds(slice).contains("goal.G-W1.target"));
        assertEquals("80", value(slice, "goal.G-W1.baseline"));
        assertEquals("75", value(slice, "goal.G-W1.target"));
        assertEquals("kg", value(slice, "goal.G-W1.unit"));
        // 不得把 display 枚举当成目标数值
        assertFalse("TARGET".equals(value(slice, "goal.G-W1.target")));
        assertEquals("TARGET", value(slice, "goal.G-W1.display"));
        assertNoProgressFields(slice);
    }

    @Test
    void g25_itemOrderDoesNotChangeFactIds() {
        ObjectNode a = weightTarget("G-A", 80, 70, "kg");
        ObjectNode b = behavior("G-B", "饭后步行");
        ObjectNode hg1 = v9Root();
        hg1.withArray("items").add(a).add(b);
        ObjectNode hg2 = v9Root();
        hg2.withArray("items").add(b.deepCopy()).add(a.deepCopy());

        AssistantFactSheet.Slice s1 = newSlice();
        AssistantFactSheet.Slice s2 = newSlice();
        AssistantContextBuilder.fillGoalsFacts(s1, hg1, null, "p", AS_OF);
        AssistantContextBuilder.fillGoalsFacts(s2, hg2, null, "p", AS_OF);

        assertEquals(factIds(s1), factIds(s2));
    }

    @Test
    void g26_matchKeyFallbackWhenNoGoalId() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("goalName", "体重");
        item.put("display", "TARGET");
        item.put("baseline", 70);
        item.put("target", 65);
        item.put("unit", "kg");
        item.put("matchKey", "OUTCOME|WEIGHT");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);

        assertTrue(factIds(slice).contains("goal.OUTCOME|WEIGHT.baseline"));
        assertTrue(factIds(slice).contains("goal.OUTCOME|WEIGHT.target"));
    }

    @Test
    void g26_derivedMatchKeyWhenMatchKeyFieldAbsent() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("goalName", "体重");
        item.put("display", "TARGET");
        item.put("target", 60);
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);

        assertTrue(factIds(slice).stream().anyMatch(id -> id.startsWith("goal.OUTCOME|WEIGHT.")));
    }

    @Test
    void g27_emptyItemsFallsBackToGoalSummary() {
        ObjectNode hg = v9Root();
        hg.putArray("items");

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, "三个月减重 5kg", "plan-x", AS_OF);

        assertEquals(AssistantConstants.STATUS_OK, slice.getStatus());
        assertEquals(1, slice.getFacts().size());
        assertEquals("goals.summary", slice.getFacts().get(0).factId());
        assertEquals("三个月减重 5kg", slice.getFacts().get(0).value());
    }

    @Test
    void rangeReadsMinMaxUnit() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalId", "G-R1");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("goalName", "体重维持带");
        item.put("display", "RANGE");
        item.put("min", 58);
        item.put("max", 62);
        item.put("unit", "kg");
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);

        assertEquals("58", value(slice, "goal.G-R1.min"));
        assertEquals("62", value(slice, "goal.G-R1.max"));
        assertEquals("kg", value(slice, "goal.G-R1.unit"));
        assertFalse(factIds(slice).contains("goal.G-R1.target"));
        assertNoProgressFields(slice);
    }

    @Test
    void behaviorReadsBehaviorSpec() {
        ObjectNode hg = v9Root();
        hg.withArray("items").add(behavior("G-HAB", "每周运动"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);

        assertEquals("EXERCISE_HABIT", value(slice, "goal.G-HAB.behaviorType"));
        assertEquals("完成率≥80%", value(slice, "goal.G-HAB.successCriteria"));
        assertFalse(factIds(slice).contains("goal.G-HAB.baseline"));
        assertFalse(factIds(slice).contains("goal.G-HAB.target"));
        assertNoProgressFields(slice);
    }

    @Test
    void pendingDoctorConfirmDoesNotEmitTargetNumbers() {
        ObjectNode item = weightTarget("G-P", 90, 80, "kg");
        item.put("pendingDoctorConfirm", true);
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "plan-p", AS_OF);

        assertFalse(factIds(slice).contains("goal.G-P.baseline"));
        assertFalse(factIds(slice).contains("goal.G-P.target"));
        assertEquals("PENDING_DOCTOR", value(slice, "goal.G-P.pending"));
        assertEquals("体重", value(slice, "goal.G-P.name"));
        assertNoProgressFields(slice);
    }

    @Test
    void pendingOnlyWithoutStableKey_emitsAggregatePending() {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalName", "待确认目标");
        item.put("pendingDoctorConfirm", true);
        // 无 goalId / matchKey / category → 无法稳定键
        ObjectNode hg = v9Root();
        hg.withArray("items").add(item);

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "plan-z", AS_OF);

        assertEquals(1, slice.getFacts().size());
        assertEquals("goals.pending", slice.getFacts().get(0).factId());
    }

    @Test
    void multiPlanLikeMix_weightGlucoseBpBehavior() {
        ObjectNode hg = v9Root();
        ArrayNode items = hg.withArray("items");
        items.add(weightTarget("G-W", 80, 72, "kg"));
        ObjectNode glucose = MAPPER.createObjectNode();
        glucose.put("goalId", "G-G");
        glucose.put("goalType", "OUTCOME");
        glucose.put("goalCategory", "BLOOD_GLUCOSE");
        glucose.put("goalName", "空腹血糖");
        glucose.put("display", "TARGET");
        glucose.put("target", 6.1);
        glucose.put("unit", "mmol/L");
        ObjectNode ms = glucose.putObject("metricSpec");
        ms.put("display", "TARGET");
        ms.put("targetValue", 6.1);
        ms.put("unit", "mmol/L");
        ms.put("glucoseSlot", "FASTING");
        items.add(glucose);
        ObjectNode bp = MAPPER.createObjectNode();
        bp.put("goalId", "G-BP");
        bp.put("goalType", "OUTCOME");
        bp.put("goalCategory", "BLOOD_PRESSURE");
        bp.put("goalName", "血压");
        bp.put("display", "TARGET");
        bp.put("sysMax", 130);
        bp.put("diaMax", 80);
        bp.put("unit", "mmHg");
        items.add(bp);
        items.add(behavior("G-H", "饮食打卡"));

        AssistantFactSheet.Slice slice = newSlice();
        AssistantContextBuilder.fillGoalsFacts(slice, hg, null, "p", AS_OF);

        assertEquals("72", value(slice, "goal.G-W.target"));
        assertEquals("6.1", value(slice, "goal.G-G.target"));
        assertEquals("130", value(slice, "goal.G-BP.sysMax"));
        assertEquals("80", value(slice, "goal.G-BP.diaMax"));
        assertNotNull(value(slice, "goal.G-H.behaviorType"));
        assertNoProgressFields(slice);
    }

    @Test
    void resolveHealthGoalItems_fromObjectAndLegacyArray() {
        ObjectNode obj = v9Root();
        obj.withArray("items").add(weightTarget("G1", 1, 2, "kg"));
        assertEquals(1, AssistantContextBuilder.resolveHealthGoalItems(obj).size());

        ArrayNode arr = MAPPER.createArrayNode();
        arr.add(weightTarget("G2", 1, 2, "kg"));
        assertEquals(1, AssistantContextBuilder.resolveHealthGoalItems(arr).size());
    }

    private static void assertNoProgressFields(AssistantFactSheet.Slice slice) {
        for (String id : factIds(slice)) {
            assertFalse(id.endsWith(".progressPct"), id);
            assertFalse(id.endsWith(".remaining"), id);
            assertFalse(id.endsWith(".drift"), id);
            assertFalse(id.endsWith(".reached"), id);
        }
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

    private static ObjectNode behavior(String id, String name) {
        ObjectNode item = MAPPER.createObjectNode();
        item.put("goalId", id);
        item.put("goalType", "BEHAVIOR");
        item.put("goalCategory", "EXERCISE_HABIT");
        item.put("goalName", name);
        ObjectNode bs = item.putObject("behaviorSpec");
        bs.put("behaviorType", "EXERCISE_HABIT");
        bs.put("successCriteria", "完成率≥80%");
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
}
