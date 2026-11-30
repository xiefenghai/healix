package com.healix.core.careplan.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import org.junit.jupiter.api.Test;

class CarePlanHealthGoalsSupportTest {

    @Test
    void upgradeV8BpMissingDiaKeepsNull() {
        ObjectNode v8 = JsonUtils.emptyObject();
        v8.put("primaryMetric", "BP");
        v8.putArray("items")
                .addObject()
                .put("metric", "BP")
                .put("sysMax", 135)
                .put("source", "INTAKE");

        ObjectNode v9 = CarePlanHealthGoalsSupport.toV9View(v8, "ver1");
        assertThat(v9.path("schema").asInt()).isEqualTo(9);
        ObjectNode item = (ObjectNode) v9.path("items").get(0);
        assertThat(item.path("goalCategory").asText()).isEqualTo("BLOOD_PRESSURE");
        assertThat(item.path("metricSpec").path("sysMax").asInt()).isEqualTo(135);
        assertThat(item.path("metricSpec").has("diaMax")).isFalse();
        assertThat(item.path("goalId").asText()).startsWith("v8-");
    }

    @Test
    void upgradeV8FpgMapsGlucoseSlotFasting() {
        ObjectNode v8 = JsonUtils.emptyObject();
        v8.put("primaryMetric", "FPG");
        v8.putArray("items")
                .addObject()
                .put("metric", "FPG")
                .put("min", 4.4)
                .put("max", 7.0);

        ObjectNode item = (ObjectNode) CarePlanHealthGoalsSupport.toV9View(v8).path("items").get(0);
        assertThat(item.path("goalCategory").asText()).isEqualTo("BLOOD_GLUCOSE");
        assertThat(item.path("metricSpec").path("glucoseSlot").asText()).isEqualTo("FASTING");
    }

    @Test
    void ingestFromLlmIgnoresAuthorityFieldsAndAssignsGoalId() {
        ObjectNode llm = JsonUtils.emptyObject();
        llm.put("horizonDays", 14);
        ObjectNode item = llm.putArray("items").addObject();
        item.put("goalId", "forged");
        item.put("source", "STAFF");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("goalName", "体重维持");
        item.put("displayPriority", "CORE");
        item.put("evidence", "首诊体重 78kg");
        item.putObject("metricSpec").put("kind", "SCALAR").put("unit", "kg").put("targetValue", 76);

        ObjectNode out = CarePlanHealthGoalsSupport.ingestFromLlm(llm, JsonUtils.emptyObject());
        ObjectNode got = (ObjectNode) out.path("items").get(0);
        assertThat(got.path("goalId").asText()).isNotEqualTo("forged");
        assertThat(got.path("source").asText()).isEqualTo("LLM");
        assertThat(got.path("reviewStatus").asText()).isEqualTo("PENDING_REVIEW");
        assertThat(got.path("staffLocked").asBoolean()).isFalse();
    }

    @Test
    void stripForPatientClearsPendingDoctorTargets() {
        ObjectNode goals = JsonUtils.emptyObject();
        goals.put("schema", 9);
        ObjectNode item = goals.putArray("items").addObject();
        item.put("goalId", "G1");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "BLOOD_PRESSURE");
        item.put("goalName", "血压管理");
        item.put("displayPriority", "CORE");
        item.put("lifecycleStatus", "ACTIVE");
        item.put("evidence", "确诊高血压");
        item.putObject("metricSpec").put("kind", "BLOOD_PRESSURE").put("sysMax", 130).put("diaMax", 80);
        item.putObject("doctorConfirm").put("required", true).put("status", "PENDING");

        ObjectNode stripped = CarePlanHealthGoalsSupport.stripForPatient(goals);
        ObjectNode out = (ObjectNode) stripped.path("items").get(0);
        assertThat(out.path("pendingDoctorConfirm").asBoolean()).isTrue();
        assertThat(out.path("uiStatus").asText()).isEqualTo("PENDING_DOCTOR");
        assertThat(out.path("metricSpec").has("sysMax")).isFalse();
        assertThat(out.path("metricSpec").has("diaMax")).isFalse();
    }

    @Test
    void mergePreservesStaffLocked() {
        ObjectNode prev = JsonUtils.emptyObject();
        prev.put("schema", 9);
        ObjectNode staff = prev.putArray("items").addObject();
        staff.put("goalId", "KEEP");
        staff.put("goalType", "OUTCOME");
        staff.put("goalCategory", "WEIGHT");
        staff.put("goalName", "健管师体重目标");
        staff.put("displayPriority", "CORE");
        staff.put("source", "STAFF");
        staff.put("staffLocked", true);
        staff.put("evidence", "手改");
        staff.put("matchKey", "OUTCOME|WEIGHT");
        staff.putObject("metricSpec").put("kind", "SCALAR").put("targetValue", 70);

        ObjectNode neu = JsonUtils.emptyObject();
        neu.put("schema", 9);
        ObjectNode llm = neu.putArray("items").addObject();
        llm.put("goalId", "NEW");
        llm.put("goalType", "OUTCOME");
        llm.put("goalCategory", "WEIGHT");
        llm.put("goalName", "AI体重");
        llm.put("displayPriority", "CORE");
        llm.put("source", "LLM");
        llm.put("evidence", "AI");
        llm.put("matchKey", "OUTCOME|WEIGHT");
        llm.putObject("metricSpec").put("kind", "SCALAR").put("targetValue", 72);

        ObjectNode merged = CarePlanHealthGoalsMerge.mergePreservingStaff(prev, neu);
        assertThat(merged.path("items")).hasSize(1);
        assertThat(merged.path("items").get(0).path("goalId").asText()).isEqualTo("KEEP");
        assertThat(merged.path("items").get(0).path("metricSpec").path("targetValue").asDouble())
                .isEqualTo(70.0);
    }

    @Test
    void fromResolverForDraftAssignsRealGoalIds() {
        ObjectNode v8 = JsonUtils.emptyObject();
        v8.put("primaryMetric", "FPG");
        v8.putArray("items")
                .addObject()
                .put("metric", "FPG")
                .put("min", 4.4)
                .put("max", 7.0);
        ObjectNode draft = CarePlanHealthGoalsSupport.fromResolverForDraft(v8, JsonUtils.emptyObject());
        ObjectNode item = (ObjectNode) draft.path("items").get(0);
        assertThat(item.path("goalId").asText()).doesNotStartWith("v8-");
        assertThat(item.path("source").asText()).isEqualTo("RESOLVER");
        assertThat(item.path("evidence").asText()).contains("模板兜底");
        assertThat(CarePlanHealthGoalsSupport.isResolverFallback(draft)).isTrue();
    }

    @Test
    void freezeBaselinesAtPublishFillsWeightFromVitals() {
        ObjectNode goals = JsonUtils.emptyObject();
        goals.put("schema", 9);
        ObjectNode item = goals.putArray("items").addObject();
        item.put("goalId", "G-W");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("metric", "WEIGHT");
        item.put("goalName", "减重");
        item.put("displayPriority", "CORE");
        item.put("lifecycleStatus", "ACTIVE");
        item.put("evidence", "首诊");
        item.put("display", "TARGET");
        item.put("target", 88);
        item.putObject("metricSpec").put("kind", "SCALAR").put("unit", "kg").put("targetValue", 88);

        ObjectNode frozen = CarePlanHealthGoalsSupport.freezeBaselinesAtPublish(
                goals, java.util.Map.of("WEIGHT", 101.0));
        ObjectNode out = (ObjectNode) frozen.path("items").get(0);
        assertThat(out.path("baseline").asDouble()).isEqualTo(101.0);
        assertThat(out.path("metricSpec").path("baselineValue").asDouble()).isEqualTo(101.0);
        assertThat(out.path("metricSpec").path("baselineSource").asText()).isEqualTo("VITAL_AT_PUBLISH");
        assertThat(out.path("valueStatus").asText()).isNotEqualTo("NEEDS_DATA");
    }

    @Test
    void freezeBaselinesAtPublishMarksNeedsBaselineWhenNoVital() {
        ObjectNode goals = JsonUtils.emptyObject();
        goals.put("schema", 9);
        ObjectNode item = goals.putArray("items").addObject();
        item.put("goalId", "G-W2");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("metric", "WEIGHT");
        item.put("goalName", "减重");
        item.put("displayPriority", "CORE");
        item.put("lifecycleStatus", "ACTIVE");
        item.put("evidence", "无体征");
        item.put("display", "TARGET");
        item.put("target", 70);
        item.putObject("metricSpec").put("kind", "SCALAR").put("targetValue", 70);

        ObjectNode frozen = CarePlanHealthGoalsSupport.freezeBaselinesAtPublish(goals, java.util.Map.of());
        ObjectNode out = (ObjectNode) frozen.path("items").get(0);
        assertThat(out.has("baseline")).isFalse();
        assertThat(out.path("valueStatus").asText()).isEqualTo("NEEDS_DATA");
        assertThat(out.path("uiStatus").asText()).isEqualTo("NEEDS_BASELINE");
    }

    @Test
    void freezeBaselinesAtPublishKeepsExistingBaseline() {
        ObjectNode goals = JsonUtils.emptyObject();
        goals.put("schema", 9);
        ObjectNode item = goals.putArray("items").addObject();
        item.put("goalId", "G-W3");
        item.put("goalType", "OUTCOME");
        item.put("goalCategory", "WEIGHT");
        item.put("metric", "WEIGHT");
        item.put("goalName", "减重");
        item.put("displayPriority", "CORE");
        item.put("lifecycleStatus", "ACTIVE");
        item.put("evidence", "手填");
        item.put("baseline", 95.5);
        item.put("target", 88);
        item.putObject("metricSpec").put("kind", "SCALAR").put("baselineValue", 95.5).put("targetValue", 88);

        ObjectNode frozen = CarePlanHealthGoalsSupport.freezeBaselinesAtPublish(
                goals, java.util.Map.of("WEIGHT", 101.0));
        ObjectNode out = (ObjectNode) frozen.path("items").get(0);
        assertThat(out.path("baseline").asDouble()).isEqualTo(95.5);
        assertThat(out.path("metricSpec").path("baselineSource").asText()).isEqualTo("UNKNOWN");
    }

    @Test
    void customTaskCodeIsStableFingerprintNotSnowflake() {
        ObjectNode registry = JsonUtils.emptyObject();
        String a = CarePlanHealthGoalsIdSupport.resolveTaskCode(
                null, "OTHER", "CUSTOM_BREATHING", null, "QD", "腹式呼吸练习", registry);
        String b = CarePlanHealthGoalsIdSupport.resolveTaskCode(
                null, "OTHER", "CUSTOM_BREATHING", null, "QD", "腹式呼吸练习", JsonUtils.emptyObject());
        assertThat(a).startsWith("CUS_");
        assertThat(a).isEqualTo(b);
        assertThat(a).doesNotContain("CUSTOM_");
        // 稳定码表命中仍用标准码
        assertThat(CarePlanHealthGoalsIdSupport.resolveTaskCode(
                        "WALK_POST_MEAL", "EXERCISE", null, null, "QD", "步行", null))
                .isEqualTo("WALK_POST_MEAL");
    }
}
