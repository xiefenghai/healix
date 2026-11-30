package com.healix.core.careplan.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * Schema V9 健康目标：读写规范化、V8 兼容视图、C 端发布过滤。
 *
 * <p>库列仍为 {@code phase_goals_json}；对外可同时暴露 healthGoals / phaseGoals。
 */
public final class CarePlanHealthGoalsSupport {

    public static final int SCHEMA_V9 = 9;

    public static final String PRIORITY_CORE = "CORE";
    public static final String PRIORITY_AUX = "AUXILIARY";
    public static final String PRIORITY_MONITORING = "MONITORING";

    public static final String TYPE_OUTCOME = "OUTCOME";
    public static final String TYPE_BEHAVIOR = "BEHAVIOR";

    public static final String SOURCE_LLM = CarePlanPhaseGoalsSupport.SOURCE_LLM;
    public static final String SOURCE_STAFF = CarePlanPhaseGoalsSupport.SOURCE_STAFF;
    public static final String SOURCE_RESOLVER = "RESOLVER";
    public static final String SOURCE_INTAKE = CarePlanPhaseGoalsSupport.SOURCE_INTAKE;
    public static final String SOURCE_MERGED = "MERGED";
    public static final String SOURCE_GUIDELINE = CarePlanPhaseGoalsSupport.SOURCE_GUIDELINE;

    private static final Set<String> OUTCOME_CATEGORIES = Set.of(
            "WEIGHT", "BMI", "BLOOD_PRESSURE", "BLOOD_GLUCOSE", "HBA1C", "WAIST");
    private static final Set<String> BEHAVIOR_CATEGORIES = Set.of(
            "EXERCISE_HABIT",
            "DIET_HABIT",
            "WATER_HABIT",
            "SLEEP_HABIT",
            "MONITOR_BP",
            "MONITOR_GLUCOSE",
            "MED_ADHERENCE",
            "OTHER_HABIT",
            "HABIT_ADHERENCE");

    private CarePlanHealthGoalsSupport() {}

    public static boolean isV9(JsonNode raw) {
        return raw != null && raw.isObject() && raw.path("schema").asInt(0) >= SCHEMA_V9;
    }

    /** 读路径：任意草稿/版本 JSON → V9 视图（不写库）。 */
    public static ObjectNode toV9View(JsonNode raw) {
        return toV9View(raw, null);
    }

    public static ObjectNode toV9View(JsonNode raw, String stableScopeId) {
        if (raw == null || raw.isNull() || !raw.isObject()) {
            ObjectNode empty = JsonUtils.emptyObject();
            empty.put("schema", SCHEMA_V9);
            empty.putArray("items");
            return empty;
        }
        if (isV9(raw)) {
            return normalizeV9(raw, CarePlanHealthGoalsWriteChannel.RESOLVER, null, false);
        }
        return upgradeFromV8(raw, stableScopeId);
    }

    /**
     * 写路径规范化。
     *
     * @param assignIds 是否为缺 goalId 的项分配新 id（Staff 编辑已有 id 时传 false 仅补缺）
     */
    public static ObjectNode normalizeV9(
            JsonNode raw,
            CarePlanHealthGoalsWriteChannel channel,
            ObjectNode taskCodeRegistry,
            boolean assignIds) {
        ObjectNode out = JsonUtils.emptyObject();
        out.put("schema", SCHEMA_V9);
        if (raw == null || raw.isNull() || !raw.isObject()) {
            out.putArray("items");
            return out;
        }
        ObjectNode src = (ObjectNode) raw;
        int horizon = src.path("horizonDays").asInt(0);
        if (horizon > 0) {
            out.put("horizonDays", horizon);
        }
        String horizonLabel = text(src, "horizonLabel");
        if (StringUtils.hasText(horizonLabel)) {
            out.put("horizonLabel", horizonLabel.trim());
        }

        ArrayNode itemsOut = out.putArray("items");
        JsonNode items = src.get("items");
        List<ObjectNode> normalized = new ArrayList<>();
        if (items != null && items.isArray()) {
            for (JsonNode n : items) {
                ObjectNode item = normalizeItemV9(n, channel, taskCodeRegistry, assignIds);
                if (item != null) {
                    normalized.add(item);
                }
            }
        }
        enforceCoreLimit(normalized);
        for (ObjectNode item : normalized) {
            itemsOut.add(item);
        }

        String primaryGoalId = text(src, "primaryGoalId");
        if (!StringUtils.hasText(primaryGoalId)) {
            primaryGoalId = pickPrimaryGoalId(normalized, text(src, "primaryMetric"));
        }
        if (StringUtils.hasText(primaryGoalId)) {
            out.put("primaryGoalId", primaryGoalId);
        }
        // 旧 C 端兼容：primaryMetric
        String primaryMetric = derivePrimaryMetric(normalized, primaryGoalId);
        if (StringUtils.hasText(primaryMetric)) {
            out.put("primaryMetric", primaryMetric);
        }
        return out;
    }

    /** LLM ingest：strip 业务状态字段后规范化，source=LLM。 */
    public static ObjectNode ingestFromLlm(JsonNode llmHealthGoals, ObjectNode taskCodeRegistry) {
        ObjectNode stripped = stripLlmAuthorityFields(llmHealthGoals);
        ObjectNode normalized =
                normalizeV9(stripped, CarePlanHealthGoalsWriteChannel.LLM, taskCodeRegistry, true);
        ArrayNode items = normalized.withArray("items");
        for (JsonNode n : items) {
            if (n instanceof ObjectNode item) {
                item.put("source", SOURCE_LLM);
                item.put("reviewStatus", "PENDING_REVIEW");
                if (!item.has("staffLocked")) {
                    item.put("staffLocked", false);
                }
                if (!StringUtils.hasText(item.path("lifecycleStatus").asText(null))) {
                    item.put("lifecycleStatus", "ACTIVE");
                }
                applyDoctorConfirmRequiredHint(item);
                item.put("matchKey", CarePlanHealthGoalsIdSupport.goalMatchKey(item));
                String scope = scopeHash(item);
                if (StringUtils.hasText(scope)) {
                    ObjectNode dc = item.with("doctorConfirm");
                    dc.put("scopeHash", scope);
                }
            }
        }
        return normalized;
    }

    /** Staff 编辑：对内容变更项标 STAFF；保留 goalId。 */
    public static ObjectNode applyStaffEdits(JsonNode previous, JsonNode incoming, ObjectNode taskCodeRegistry) {
        ObjectNode prevView = toV9View(previous);
        Map<String, ObjectNode> prevById = indexByGoalId(prevView);
        Map<String, ObjectNode> prevByMatch = indexByMatchKey(prevView);
        ObjectNode prepared = prepareIncomingStaff(incoming, prevByMatch);
        ObjectNode normalized =
                normalizeV9(prepared, CarePlanHealthGoalsWriteChannel.STAFF, taskCodeRegistry, true);
        ArrayNode items = normalized.withArray("items");
        for (JsonNode n : items) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            String id = item.path("goalId").asText(null);
            ObjectNode old = StringUtils.hasText(id) ? prevById.get(id) : null;
            if (old == null) {
                String mk = CarePlanHealthGoalsIdSupport.goalMatchKey(item);
                old = StringUtils.hasText(mk) ? prevByMatch.get(mk) : null;
                if (old != null && StringUtils.hasText(old.path("goalId").asText(null))) {
                    item.put("goalId", old.path("goalId").asText());
                }
            }
            if (old == null) {
                item.put("source", SOURCE_STAFF);
                item.put("staffLocked", true);
            } else if (contentChanged(old, item)) {
                item.put("source", SOURCE_STAFF);
                if (old.path("staffLocked").asBoolean(false)) {
                    item.put("staffLocked", true);
                }
                // 靶值变更使医确过期
                staleDoctorConfirmIfNeeded(old, item);
            } else {
                // 保留原业务状态
                copyAuthority(old, item);
            }
            item.put("matchKey", CarePlanHealthGoalsIdSupport.goalMatchKey(item));
        }
        return normalized;
    }

    /**
     * 草稿写回：读兼容升 V9；V8 派生 id（v8-…）换成持久 Snowflake，供后续编辑/merge。
     */
    public static ObjectNode prepareForDraftWrite(JsonNode raw, String draftId, ObjectNode taskCodeRegistry) {
        if (raw == null || raw.isNull() || !raw.isObject()) {
            ObjectNode empty = JsonUtils.emptyObject();
            empty.put("schema", SCHEMA_V9);
            empty.putArray("items");
            return empty;
        }
        ObjectNode v9;
        if (isV9(raw)) {
            v9 = normalizeV9(raw, CarePlanHealthGoalsWriteChannel.RESOLVER, taskCodeRegistry, true);
        } else {
            v9 = upgradeFromV8(raw, draftId);
        }
        reassignDerivedGoalIds(v9);
        String primaryMetric = text(v9, "primaryMetric");
        String primaryGoalId = pickPrimaryGoalId(listItems(v9), primaryMetric);
        if (StringUtils.hasText(primaryGoalId)) {
            v9.put("primaryGoalId", primaryGoalId);
        }
        return v9;
    }

    /** Resolver 兜底结果升级为 V9（source=RESOLVER），缺数据友好：不把指南默认当已确认患者靶。 */
    public static ObjectNode fromResolverV8(JsonNode v8PhaseGoals) {
        ObjectNode v9 = upgradeFromV8(v8PhaseGoals, null);
        ArrayNode items = v9.withArray("items");
        for (JsonNode n : items) {
            if (n instanceof ObjectNode item) {
                if (!StringUtils.hasText(item.path("source").asText(null))
                        || SOURCE_GUIDELINE.equalsIgnoreCase(item.path("source").asText())) {
                    item.put("source", SOURCE_RESOLVER);
                }
                // 指南默认靶 → MONITORING + 不作为已确认治疗靶
                if (SOURCE_RESOLVER.equals(item.path("source").asText())
                        || SOURCE_GUIDELINE.equalsIgnoreCase(item.path("source").asText())) {
                    if (!PRIORITY_CORE.equals(item.path("displayPriority").asText())) {
                        item.put("displayPriority", PRIORITY_MONITORING);
                    }
                }
            }
        }
        return v9;
    }

    /**
     * 生成落库用 Resolver 兜底：升 V9、发真 goalId、改写占位 evidence（勿长期留 v8-x-*）。
     */
    public static ObjectNode fromResolverForDraft(JsonNode v8PhaseGoals, ObjectNode taskCodeRegistry) {
        ObjectNode v9 = fromResolverV8(v8PhaseGoals);
        for (ObjectNode item : listItems(v9)) {
            String evidence = text(item, "evidence");
            if (!StringUtils.hasText(evidence) || evidence.contains("V8升级") || evidence.contains("历史方案目标")) {
                item.put("evidence", "服务端模板兜底（模型未返回 healthGoals）");
                item.put("evidenceIncomplete", true);
            }
            item.put("source", SOURCE_RESOLVER);
        }
        return prepareForDraftWrite(v9, null, taskCodeRegistry);
    }

    /** 是否整包都是 RESOLVER 兜底（用于 WARN）。 */
    public static boolean isResolverFallback(JsonNode goals) {
        if (isEmpty(goals)) {
            return true;
        }
        boolean any = false;
        for (JsonNode n : goals.path("items")) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            any = true;
            if (!SOURCE_RESOLVER.equalsIgnoreCase(item.path("source").asText(""))) {
                return false;
            }
        }
        return any;
    }

    private static void reassignDerivedGoalIds(ObjectNode v9) {
        for (ObjectNode item : listItems(v9)) {
            String id = item.path("goalId").asText("");
            if (!StringUtils.hasText(id) || id.startsWith("v8-")) {
                item.put("goalId", CarePlanHealthGoalsIdSupport.newGoalId());
            }
        }
    }

    /**
     * 发布时冻结「方案时点基线」：结果型目标若尚无 baseline，用发布时刻最近有效体征写入；
     * 仍无则标 {@code valueStatus=NEEDS_DATA}（C 端映射 NEEDS_BASELINE，禁止假进度）。
     * 已有 baseline 不覆盖（人工确认的方案基线优先）。
     *
     * @param latestByMetric 体征类型 → 数值，如 WEIGHT / BLOOD_PRESSURE_SYS / BLOOD_GLUCOSE
     */
    public static ObjectNode freezeBaselinesAtPublish(JsonNode goals, Map<String, Double> latestByMetric) {
        ObjectNode v9 = toV9View(goals);
        Map<String, Double> metrics = latestByMetric == null ? Map.of() : latestByMetric;
        for (ObjectNode item : listItems(v9)) {
            if (!TYPE_OUTCOME.equalsIgnoreCase(item.path("goalType").asText())) {
                continue;
            }
            String category = upper(item.path("goalCategory").asText(), "");
            String metric = upper(item.path("metric").asText(), category);
            Double existing = CarePlanPhaseGoalsSupport.asDouble(item.get("baseline"));
            if (existing == null && item.path("metricSpec").isObject()) {
                existing = CarePlanPhaseGoalsSupport.asDouble(item.path("metricSpec").get("baselineValue"));
            }
            if (existing != null && Double.isFinite(existing)) {
                ensureBaselineMirrored(item, round1(existing), item.path("metricSpec").path("baselineSource").asText(null));
                // 已有基线则从 NEEDS_DATA 恢复为可推进
                if ("NEEDS_DATA".equalsIgnoreCase(item.path("valueStatus").asText())) {
                    item.put("valueStatus", "OK");
                }
                continue;
            }
            Double fromVital = resolvePublishBaseline(metric, category, metrics);
            if (fromVital != null && Double.isFinite(fromVital)) {
                ensureBaselineMirrored(item, round1(fromVital), "VITAL_AT_PUBLISH");
                if ("NEEDS_DATA".equalsIgnoreCase(item.path("valueStatus").asText())) {
                    item.put("valueStatus", "OK");
                }
            } else if (needsBaselineForProgress(metric, category, item)) {
                item.put("valueStatus", "NEEDS_DATA");
                item.put("uiStatus", "NEEDS_BASELINE");
            }
        }
        return v9;
    }

    private static boolean needsBaselineForProgress(String metric, String category, ObjectNode item) {
        // 体重靶值型进度必须有基线；区间维持可仅有 min/max
        if ("WEIGHT".equals(metric) || "WEIGHT".equals(category) || "BMI".equals(category)) {
            Double target = CarePlanPhaseGoalsSupport.asDouble(item.get("target"));
            if (target == null && item.path("metricSpec").isObject()) {
                target = CarePlanPhaseGoalsSupport.asDouble(item.path("metricSpec").get("targetValue"));
            }
            String display = upper(item.path("display").asText(item.path("metricSpec").path("display").asText("")), "TARGET");
            return target != null && !"RANGE".equals(display);
        }
        return false;
    }

    private static Double resolvePublishBaseline(String metric, String category, Map<String, Double> metrics) {
        if ("WEIGHT".equals(metric) || "WEIGHT".equals(category) || "BMI".equals(category)) {
            return metrics.get("WEIGHT");
        }
        if ("BP".equals(metric) || "BLOOD_PRESSURE".equals(category)) {
            return metrics.get("BLOOD_PRESSURE_SYS");
        }
        if ("FPG".equals(metric)
                || "HBA1C".equals(metric)
                || "BLOOD_GLUCOSE".equals(category)
                || "HBA1C".equals(category)) {
            return metrics.get("BLOOD_GLUCOSE");
        }
        if ("WAIST".equals(metric) || "WAIST".equals(category)) {
            return metrics.get("WAIST");
        }
        return null;
    }

    private static void ensureBaselineMirrored(ObjectNode item, double baseline, String source) {
        item.put("baseline", baseline);
        ObjectNode spec = item.path("metricSpec").isObject()
                ? (ObjectNode) item.get("metricSpec")
                : item.putObject("metricSpec");
        spec.put("baselineValue", baseline);
        if (StringUtils.hasText(source)) {
            spec.put("baselineSource", source.trim().toUpperCase(Locale.ROOT));
        } else if (!spec.hasNonNull("baselineSource")) {
            spec.put("baselineSource", "UNKNOWN");
        }
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    /** C 端可见：剥离未确认临床靶，写入 pendingDoctorConfirm。 */
    public static ObjectNode stripForPatient(JsonNode goals) {
        ObjectNode view = toV9View(goals);
        ArrayNode items = view.withArray("items");
        ArrayNode filtered = JsonUtils.mapper().createArrayNode();
        for (JsonNode n : items) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            String life = item.path("lifecycleStatus").asText("ACTIVE");
            if ("PAUSED".equalsIgnoreCase(life) || "RETIRED".equalsIgnoreCase(life)) {
                continue;
            }
            ObjectNode copy = item.deepCopy();
            boolean pendingDoctor = isPendingDoctorConfirm(copy);
            copy.put("pendingDoctorConfirm", pendingDoctor);
            if (pendingDoctor) {
                clearTargetValues(copy);
                copy.put("uiStatus", "PENDING_DOCTOR");
            } else if ("NEEDS_DATA".equalsIgnoreCase(copy.path("valueStatus").asText())) {
                copy.put("uiStatus", "NEEDS_BASELINE");
            } else if (!copy.hasNonNull("uiStatus")) {
                copy.put("uiStatus", "IN_PROGRESS");
            }
            // 不把医生内部意见下发
            JsonNode dc = copy.get("doctorConfirm");
            if (dc != null && dc.isObject()) {
                ObjectNode slim = JsonUtils.emptyObject();
                slim.put("required", dc.path("required").asBoolean(false));
                slim.put("status", dc.path("status").asText("NOT_REQUIRED"));
                copy.set("doctorConfirm", slim);
            }
            filtered.add(copy);
        }
        view.set("items", filtered);
        return view;
    }

    public static String deriveGoalSummary(JsonNode goals) {
        ObjectNode v9 = toV9View(goals);
        // 优先用结构化；回退旧 compose
        String fromV9 = composeV9Summary(v9);
        if (StringUtils.hasText(fromV9)) {
            return fromV9;
        }
        return CarePlanPhaseGoalsSupport.composeGoalSummary(downgradeCompatFlat(v9));
    }

    public static boolean isEmpty(JsonNode goals) {
        if (goals == null || goals.isNull() || !goals.isObject()) {
            return true;
        }
        JsonNode items = goals.get("items");
        return items == null || !items.isArray() || items.isEmpty();
    }

    // —— V8 upgrade ——

    static ObjectNode upgradeFromV8(JsonNode raw, String stableScopeId) {
        ObjectNode v8 = CarePlanPhaseGoalsSupport.normalize(raw);
        ObjectNode out = JsonUtils.emptyObject();
        out.put("schema", SCHEMA_V9);
        if (v8.path("horizonDays").asInt(0) > 0) {
            out.put("horizonDays", v8.path("horizonDays").asInt());
        }
        String hl = text(v8, "horizonLabel");
        if (StringUtils.hasText(hl)) {
            out.put("horizonLabel", hl);
        }
        String primaryMetric = text(v8, "primaryMetric");
        ArrayNode itemsOut = out.putArray("items");
        JsonNode items = v8.get("items");
        String primaryGoalId = null;
        if (items != null && items.isArray()) {
            for (JsonNode n : items) {
                ObjectNode item = upgradeItemFromV8(n, stableScopeId, primaryMetric);
                if (item != null) {
                    itemsOut.add(item);
                    if (primaryGoalId == null
                            && primaryMetric != null
                            && primaryMetric.equalsIgnoreCase(item.path("metric").asText())) {
                        primaryGoalId = item.path("goalId").asText(null);
                    }
                }
            }
        }
        if (!StringUtils.hasText(primaryGoalId) && !itemsOut.isEmpty()) {
            primaryGoalId = itemsOut.get(0).path("goalId").asText(null);
        }
        if (StringUtils.hasText(primaryGoalId)) {
            out.put("primaryGoalId", primaryGoalId);
        }
        if (StringUtils.hasText(primaryMetric)) {
            out.put("primaryMetric", primaryMetric);
        }
        return out;
    }

    private static ObjectNode upgradeItemFromV8(JsonNode n, String stableScopeId, String primaryMetric) {
        if (n == null || !n.isObject()) {
            return null;
        }
        String metric = CarePlanPhaseGoalsSupport.normalizeMetric(n.path("metric").asText(null));
        if (!StringUtils.hasText(metric)) {
            return null;
        }
        ObjectNode item = JsonUtils.emptyObject();
        item.put("goalId", CarePlanHealthGoalsIdSupport.derivedV8GoalId(stableScopeId, metric));
        item.put("metric", metric);
        boolean habit = CarePlanPhaseGoalsSupport.METRIC_HABIT.equals(metric);
        item.put("goalType", habit ? TYPE_BEHAVIOR : TYPE_OUTCOME);
        item.put("goalCategory", mapMetricToCategory(metric));
        item.put(
                "goalName",
                switch (metric) {
                    case CarePlanPhaseGoalsSupport.METRIC_WEIGHT -> "体重管理";
                    case CarePlanPhaseGoalsSupport.METRIC_BP -> "血压管理";
                    case CarePlanPhaseGoalsSupport.METRIC_FPG -> "血糖管理";
                    case CarePlanPhaseGoalsSupport.METRIC_HBA1C -> "糖化血红蛋白";
                    case CarePlanPhaseGoalsSupport.METRIC_WAIST -> "腰围管理";
                    case CarePlanPhaseGoalsSupport.METRIC_HABIT -> "方案执行习惯";
                    default -> metric;
                });
        boolean isPrimary = primaryMetric != null && primaryMetric.equalsIgnoreCase(metric);
        item.put("displayPriority", isPrimary ? PRIORITY_CORE : PRIORITY_AUX);
        item.put("medicalRiskLevel", "NONE");
        String source = text(n, "source");
        item.put("source", StringUtils.hasText(source) ? source.toUpperCase(Locale.ROOT) : SOURCE_RESOLVER);
        item.put("reviewStatus", "PENDING_REVIEW");
        item.put("staffLocked", false);
        item.put("lifecycleStatus", "ACTIVE");
        item.put("evidence", "历史方案目标（V8升级）");
        item.put("evidenceIncomplete", true);
        item.put("valueStatus", "OK");

        if (habit) {
            ObjectNode behavior = item.putObject("behaviorSpec");
            behavior.put("behaviorType", "PLAN_ADHERENCE");
            Double min = CarePlanPhaseGoalsSupport.asDouble(n.get("min"));
            if (min != null) {
                behavior.put("successCriteria", "完成率≥" + min + "%");
                item.put("min", min);
            }
            item.putNull("metricSpec");
        } else {
            ObjectNode spec = item.putObject("metricSpec");
            String display = text(n, "display");
            if (StringUtils.hasText(display)) {
                spec.put("display", display.toUpperCase(Locale.ROOT));
            }
            String unit = text(n, "unit");
            if (StringUtils.hasText(unit)) {
                spec.put("unit", unit);
                item.put("unit", unit);
            }
            if (CarePlanPhaseGoalsSupport.METRIC_BP.equals(metric)) {
                spec.put("kind", "BLOOD_PRESSURE");
                // 缺侧保持 null，禁止默认 130/80
                copyIntIfPresent(n, spec, item, "sysMax");
                copyIntIfPresent(n, spec, item, "diaMax");
                copyIntIfPresent(n, spec, item, "sysMin");
                copyIntIfPresent(n, spec, item, "diaMin");
                Double baseline = CarePlanPhaseGoalsSupport.asDouble(n.get("baseline"));
                if (baseline != null) {
                    // 无法区分收/舒：不伪造双侧
                    spec.put("baselineValue", baseline);
                    spec.put("baselineSource", "UNKNOWN");
                    item.put("baseline", baseline);
                }
                if (!spec.has("sysMax") && !spec.has("diaMax")) {
                    item.put("valueStatus", "NEEDS_DATA");
                } else if (!spec.has("sysMax") || !spec.has("diaMax")) {
                    item.put("valueStatus", "PARTIAL_TARGET");
                }
            } else if (CarePlanPhaseGoalsSupport.METRIC_FPG.equals(metric)) {
                spec.put("kind", "BLOOD_GLUCOSE");
                spec.put("glucoseSlot", "FASTING");
                copyNum(n, spec, item, "baseline", "baselineValue");
                copyNum(n, spec, item, "target", "targetValue");
                copyNum(n, spec, item, "min", "targetMin");
                copyNum(n, spec, item, "max", "targetMax");
            } else {
                spec.put("kind", "SCALAR");
                copyNum(n, spec, item, "baseline", "baselineValue");
                copyNum(n, spec, item, "target", "targetValue");
                copyNum(n, spec, item, "min", "targetMin");
                copyNum(n, spec, item, "max", "targetMax");
            }
            item.putNull("behaviorSpec");
        }
        item.put("matchKey", CarePlanHealthGoalsIdSupport.goalMatchKey(item));
        ObjectNode dc = item.putObject("doctorConfirm");
        dc.put("required", false);
        dc.put("status", "NOT_REQUIRED");
        item.put("pendingDoctorConfirm", false);
        return item;
    }

    private static ObjectNode normalizeItemV9(
            JsonNode n,
            CarePlanHealthGoalsWriteChannel channel,
            ObjectNode registry,
            boolean assignIds) {
        if (n == null || !n.isObject()) {
            return null;
        }
        // 若仍是纯 V8 item（有 metric 无 goalCategory）
        if (!n.hasNonNull("goalCategory") && n.hasNonNull("metric") && !n.has("metricSpec") && !n.has("behaviorSpec")) {
            return upgradeItemFromV8(n, null, null);
        }
        String goalType = upper(text(n, "goalType"), null);
        String category = upper(text(n, "goalCategory"), null);
        if (!StringUtils.hasText(category) && n.hasNonNull("metric")) {
            category = mapMetricToCategory(CarePlanPhaseGoalsSupport.normalizeMetric(n.path("metric").asText()));
        }
        if (!StringUtils.hasText(goalType)) {
            goalType = BEHAVIOR_CATEGORIES.contains(category) ? TYPE_BEHAVIOR : TYPE_OUTCOME;
        }
        if (!StringUtils.hasText(category)) {
            return null;
        }
        if (TYPE_OUTCOME.equals(goalType) && !OUTCOME_CATEGORIES.contains(category) && !"FPG".equals(category) && !"BP".equals(category)) {
            // 宽松：允许 HABIT 走行为
            if (BEHAVIOR_CATEGORIES.contains(category)) {
                goalType = TYPE_BEHAVIOR;
            }
        }

        ObjectNode item = JsonUtils.emptyObject();
        String goalId = text(n, "goalId");
        if (!StringUtils.hasText(goalId) && assignIds) {
            goalId = CarePlanHealthGoalsIdSupport.newGoalId();
        }
        if (StringUtils.hasText(goalId)) {
            item.put("goalId", goalId);
        }
        item.put("goalType", goalType);
        item.put("goalCategory", normalizeCategory(category));
        // V8 兼容 flat metric
        item.put("metric", categoryToCompatMetric(item.path("goalCategory").asText()));

        String name = text(n, "goalName");
        item.put("goalName", StringUtils.hasText(name) ? name.trim() : item.path("goalCategory").asText());

        String priority = upper(text(n, "displayPriority"), PRIORITY_AUX);
        if (!PRIORITY_CORE.equals(priority) && !PRIORITY_MONITORING.equals(priority)) {
            priority = PRIORITY_AUX;
        }
        item.put("displayPriority", priority);
        String risk = upper(text(n, "medicalRiskLevel"), "NONE");
        item.put("medicalRiskLevel", risk);

        int period = n.path("managementPeriodDays").asInt(0);
        if (period > 0) {
            item.put("managementPeriodDays", period);
        }
        copyText(n, item, "evaluationMethod");
        String evidence = text(n, "evidence");
        if (StringUtils.hasText(evidence)) {
            item.put("evidence", evidence.trim());
        } else {
            item.put("evidence", "");
            item.put("evidenceIncomplete", true);
        }
        String valueStatus = upper(text(n, "valueStatus"), "OK");
        item.put("valueStatus", valueStatus);
        item.put("sort", n.path("sort").asInt(0));
        item.put("lifecycleStatus", upper(text(n, "lifecycleStatus"), "ACTIVE"));

        // source：按通道，不信任入参（LLM/默认）
        if (channel == CarePlanHealthGoalsWriteChannel.LLM) {
            item.put("source", SOURCE_LLM);
        } else if (channel == CarePlanHealthGoalsWriteChannel.RESOLVER) {
            String existing = text(n, "source");
            item.put("source", StringUtils.hasText(existing) ? existing : SOURCE_RESOLVER);
        } else {
            // STAFF 通道：先拷贝，外层 applyStaffEdits 再改
            String existing = text(n, "source");
            if (StringUtils.hasText(existing)) {
                item.put("source", existing.toUpperCase(Locale.ROOT));
            }
        }
        item.put("reviewStatus", upper(text(n, "reviewStatus"), "PENDING_REVIEW"));
        item.put("staffLocked", n.path("staffLocked").asBoolean(false));

        if (TYPE_BEHAVIOR.equals(goalType)) {
            JsonNode bs = n.get("behaviorSpec");
            if (bs != null && bs.isObject()) {
                item.set("behaviorSpec", bs.deepCopy());
            } else {
                item.putObject("behaviorSpec").put("behaviorType", "OTHER");
            }
            item.putNull("metricSpec");
        } else {
            JsonNode ms = n.get("metricSpec");
            if (ms != null && ms.isObject()) {
                ObjectNode spec = ((ObjectNode) ms).deepCopy();
                // NEEDS_DATA 时清空靶值
                if ("NEEDS_DATA".equals(valueStatus)) {
                    clearSpecTargets(spec);
                }
                item.set("metricSpec", spec);
                mirrorFlatFromSpec(item, spec);
            } else {
                // 从 flat 字段组装
                item.set("metricSpec", buildSpecFromFlat(n, item.path("goalCategory").asText()));
                mirrorFlatFromSpec(item, (ObjectNode) item.get("metricSpec"));
            }
            item.putNull("behaviorSpec");
        }

        // linkedTaskCodes
        ArrayNode linked = item.putArray("linkedTaskCodes");
        JsonNode intent = n.get("taskIntent");
        String hint = intent != null ? text(intent, "stableCodeHint") : null;
        if (!StringUtils.hasText(hint)) {
            hint = text(n, "codeHint");
        }
        JsonNode existingLinked = n.get("linkedTaskCodes");
        if (existingLinked != null && existingLinked.isArray() && !existingLinked.isEmpty()) {
            for (JsonNode c : existingLinked) {
                if (c != null && c.isTextual() && StringUtils.hasText(c.asText())) {
                    linked.add(c.asText().trim().toUpperCase(Locale.ROOT));
                }
            }
        } else {
            String behaviorType =
                    item.path("behaviorSpec").path("behaviorType").asText(null);
            String related = intent != null ? text(intent, "relatedRef") : null;
            String intentCategory = intent != null ? text(intent, "category") : null;
            String code = CarePlanHealthGoalsIdSupport.resolveTaskCode(
                    hint,
                    intentCategory,
                    behaviorType,
                    related,
                    item.path("behaviorSpec").path("frequency").asText("QD"),
                    item.path("goalName").asText(null),
                    registry);
            linked.add(code);
        }

        // doctorConfirm：忽略 LLM 完整对象，仅保留/重建 required
        ObjectNode dc = item.putObject("doctorConfirm");
        JsonNode inDc = n.get("doctorConfirm");
        boolean required = inDc != null && inDc.path("required").asBoolean(false);
        String status = inDc != null ? text(inDc, "status") : null;
        if (channel == CarePlanHealthGoalsWriteChannel.LLM) {
            dc.put("required", required);
            dc.put("status", required ? "PENDING" : "NOT_REQUIRED");
        } else if (inDc != null && inDc.isObject()) {
            dc.setAll((ObjectNode) inDc.deepCopy());
            // Staff 不得写入 CONFIRMED
            if (channel == CarePlanHealthGoalsWriteChannel.STAFF
                    && "CONFIRMED".equalsIgnoreCase(dc.path("status").asText())) {
                dc.put("status", StringUtils.hasText(status) && !"CONFIRMED".equalsIgnoreCase(status)
                        ? status
                        : (required ? "PENDING" : "NOT_REQUIRED"));
                dc.remove("confirmedByStaffId");
                dc.remove("confirmedAt");
                dc.remove("opinion");
            }
        } else {
            dc.put("required", false);
            dc.put("status", "NOT_REQUIRED");
        }
        item.put("pendingDoctorConfirm", isPendingDoctorConfirm(item));
        item.put("matchKey", CarePlanHealthGoalsIdSupport.goalMatchKey(item));
        return item;
    }

    private static ObjectNode stripLlmAuthorityFields(JsonNode raw) {
        if (raw == null || !raw.isObject()) {
            return JsonUtils.emptyObject();
        }
        ObjectNode copy = ((ObjectNode) raw).deepCopy();
        JsonNode items = copy.get("items");
        if (items != null && items.isArray()) {
            for (JsonNode n : items) {
                if (n instanceof ObjectNode item) {
                    item.remove("goalId");
                    item.remove("source");
                    item.remove("reviewStatus");
                    item.remove("staffLocked");
                    item.remove("doctorConfirm");
                    item.remove("scopeHash");
                    item.remove("matchKey");
                    item.remove("pendingDoctorConfirm");
                    item.remove("uiStatus");
                    item.remove("lifecycleStatus");
                }
            }
        }
        return copy;
    }

    private static void enforceCoreLimit(List<ObjectNode> items) {
        List<ObjectNode> cores = items.stream()
                .filter(i -> PRIORITY_CORE.equals(i.path("displayPriority").asText()))
                .sorted(Comparator.comparingInt(i -> i.path("sort").asInt(0)))
                .toList();
        if (cores.size() <= 3) {
            return;
        }
        for (int i = 3; i < cores.size(); i++) {
            cores.get(i).put("displayPriority", PRIORITY_AUX);
        }
        // WEIGHT 与 BMI 互斥 CORE
        boolean hasWeightCore = items.stream()
                .anyMatch(i -> PRIORITY_CORE.equals(i.path("displayPriority").asText())
                        && "WEIGHT".equals(i.path("goalCategory").asText()));
        if (hasWeightCore) {
            for (ObjectNode i : items) {
                if (PRIORITY_CORE.equals(i.path("displayPriority").asText())
                        && "BMI".equals(i.path("goalCategory").asText())) {
                    i.put("displayPriority", PRIORITY_AUX);
                }
            }
        }
    }

    private static void applyDoctorConfirmRequiredHint(ObjectNode item) {
        if (!TYPE_OUTCOME.equals(item.path("goalType").asText())) {
            return;
        }
        String cat = item.path("goalCategory").asText("");
        boolean hasTarget = hasAnyTarget(item);
        boolean highRisk = switch (item.path("medicalRiskLevel").asText("NONE")) {
            case "HIGH", "MODERATE" -> true;
            default -> false;
        };
        boolean clinical = Set.of("BLOOD_PRESSURE", "BLOOD_GLUCOSE", "HBA1C").contains(cat);
        ObjectNode dc = item.with("doctorConfirm");
        if (clinical && hasTarget && highRisk) {
            dc.put("required", true);
            if (!"CONFIRMED".equalsIgnoreCase(dc.path("status").asText())) {
                dc.put("status", "PENDING");
            }
        } else if (!dc.path("required").asBoolean(false)) {
            dc.put("required", false);
            dc.put("status", hasTarget ? "NOT_REQUIRED" : "NOT_REQUIRED_YET");
        }
    }

    private static boolean isPendingDoctorConfirm(ObjectNode item) {
        JsonNode dc = item.get("doctorConfirm");
        if (dc == null || !dc.path("required").asBoolean(false)) {
            return false;
        }
        String st = dc.path("status").asText("");
        return !"CONFIRMED".equalsIgnoreCase(st);
    }

    private static void clearTargetValues(ObjectNode item) {
        JsonNode ms = item.get("metricSpec");
        if (ms instanceof ObjectNode spec) {
            clearSpecTargets(spec);
        }
        item.remove("target");
        item.remove("min");
        item.remove("max");
        item.remove("sysMax");
        item.remove("diaMax");
        item.remove("sysMin");
        item.remove("diaMin");
        item.remove("targetValue");
        item.remove("targetMin");
        item.remove("targetMax");
    }

    private static void clearSpecTargets(ObjectNode spec) {
        spec.remove("targetValue");
        spec.remove("targetMin");
        spec.remove("targetMax");
        spec.remove("sysMax");
        spec.remove("diaMax");
        spec.remove("sysMin");
        spec.remove("diaMin");
    }

    private static boolean hasAnyTarget(ObjectNode item) {
        JsonNode ms = item.path("metricSpec");
        return ms.hasNonNull("targetValue")
                || ms.hasNonNull("targetMin")
                || ms.hasNonNull("targetMax")
                || ms.hasNonNull("sysMax")
                || ms.hasNonNull("diaMax")
                || item.hasNonNull("target")
                || item.hasNonNull("sysMax");
    }

    private static String scopeHash(ObjectNode item) {
        ObjectNode ms = item.path("metricSpec").isObject() ? (ObjectNode) item.path("metricSpec") : JsonUtils.emptyObject();
        StringBuilder sb = new StringBuilder();
        sb.append(item.path("goalCategory").asText("")).append(':');
        appendNum(sb, "tv", ms.get("targetValue"));
        appendNum(sb, "tmin", ms.get("targetMin"));
        appendNum(sb, "tmax", ms.get("targetMax"));
        appendNum(sb, "sys", ms.get("sysMax"));
        appendNum(sb, "dia", ms.get("diaMax"));
        appendNum(sb, "slot", ms.get("glucoseSlot"));
        return sb.length() <= 1 ? null : Integer.toHexString(sb.toString().hashCode());
    }

    private static void appendNum(StringBuilder sb, String k, JsonNode n) {
        if (n != null && !n.isNull()) {
            sb.append(k).append('=').append(n.asText()).append(';');
        }
    }

    private static void staleDoctorConfirmIfNeeded(ObjectNode oldItem, ObjectNode newItem) {
        if (!"CONFIRMED".equalsIgnoreCase(oldItem.path("doctorConfirm").path("status").asText())) {
            return;
        }
        String oldHash = scopeHash(oldItem);
        String newHash = scopeHash(newItem);
        if (oldHash != null && oldHash.equals(newHash)) {
            return;
        }
        ObjectNode dc = newItem.with("doctorConfirm");
        dc.put("required", true);
        dc.put("status", "STALE");
        dc.put("invalidatedAt", java.time.Instant.now().toString());
        dc.put("invalidateReason", "TARGET_CHANGED");
        dc.remove("confirmedByStaffId");
        dc.remove("confirmedAt");
        dc.remove("opinion");
    }

    private static boolean contentChanged(ObjectNode oldItem, ObjectNode newItem) {
        return !flatContent(oldItem).equals(flatContent(newItem));
    }

    private static String flatContent(ObjectNode item) {
        ObjectNode copy = item.deepCopy();
        copy.remove("source");
        copy.remove("reviewStatus");
        copy.remove("staffLocked");
        copy.remove("doctorConfirm");
        copy.remove("pendingDoctorConfirm");
        copy.remove("uiStatus");
        copy.remove("matchKey");
        copy.remove("scopeHash");
        return copy.toString();
    }

    private static void copyAuthority(ObjectNode from, ObjectNode to) {
        if (from.hasNonNull("source")) {
            to.put("source", from.path("source").asText());
        }
        if (from.has("staffLocked")) {
            to.put("staffLocked", from.path("staffLocked").asBoolean(false));
        }
        if (from.has("reviewStatus")) {
            to.put("reviewStatus", from.path("reviewStatus").asText());
        }
        if (from.path("doctorConfirm").isObject()) {
            to.set("doctorConfirm", from.path("doctorConfirm").deepCopy());
        }
    }

    private static Map<String, ObjectNode> indexByGoalId(ObjectNode goals) {
        Map<String, ObjectNode> map = new LinkedHashMap<>();
        for (ObjectNode o : listItems(goals)) {
            if (StringUtils.hasText(o.path("goalId").asText(null))) {
                map.put(o.path("goalId").asText(), o);
            }
        }
        return map;
    }

    private static Map<String, ObjectNode> indexByMatchKey(ObjectNode goals) {
        Map<String, ObjectNode> map = new LinkedHashMap<>();
        for (ObjectNode o : listItems(goals)) {
            String mk = o.path("matchKey").asText(null);
            if (!StringUtils.hasText(mk)) {
                mk = CarePlanHealthGoalsIdSupport.goalMatchKey(o);
            }
            if (StringUtils.hasText(mk) && !map.containsKey(mk)) {
                map.put(mk, o);
            }
        }
        return map;
    }

    private static ObjectNode prepareIncomingStaff(JsonNode incoming, Map<String, ObjectNode> prevByMatch) {
        ObjectNode asV9;
        if (incoming != null && incoming.isObject() && isV9(incoming)) {
            asV9 = ((ObjectNode) incoming).deepCopy();
        } else if (incoming != null && incoming.isObject()) {
            asV9 = upgradeFromV8(incoming, null);
        } else {
            asV9 = JsonUtils.emptyObject();
            asV9.put("schema", SCHEMA_V9);
            asV9.putArray("items");
        }
        for (JsonNode n : asV9.path("items")) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            if (StringUtils.hasText(item.path("goalId").asText(null))) {
                continue;
            }
            String mk = CarePlanHealthGoalsIdSupport.goalMatchKey(item);
            ObjectNode old = StringUtils.hasText(mk) ? prevByMatch.get(mk) : null;
            if (old != null && StringUtils.hasText(old.path("goalId").asText(null))) {
                item.put("goalId", old.path("goalId").asText());
            }
        }
        return asV9;
    }

    private static List<ObjectNode> listItems(ObjectNode goals) {
        List<ObjectNode> list = new ArrayList<>();
        JsonNode items = goals == null ? null : goals.path("items");
        if (items != null && items.isArray()) {
            for (JsonNode n : items) {
                if (n instanceof ObjectNode o) {
                    list.add(o);
                }
            }
        }
        return list;
    }

    private static String pickPrimaryGoalId(List<ObjectNode> items, String primaryMetric) {
        for (ObjectNode i : items) {
            if (PRIORITY_CORE.equals(i.path("displayPriority").asText())) {
                return i.path("goalId").asText(null);
            }
        }
        if (StringUtils.hasText(primaryMetric)) {
            String cat = mapMetricToCategory(primaryMetric);
            for (ObjectNode i : items) {
                if (cat.equals(i.path("goalCategory").asText())) {
                    return i.path("goalId").asText(null);
                }
            }
        }
        return items.isEmpty() ? null : items.get(0).path("goalId").asText(null);
    }

    private static String derivePrimaryMetric(List<ObjectNode> items, String primaryGoalId) {
        for (ObjectNode i : items) {
            if (StringUtils.hasText(primaryGoalId) && primaryGoalId.equals(i.path("goalId").asText())) {
                return i.path("metric").asText(null);
            }
        }
        return items.isEmpty() ? null : items.get(0).path("metric").asText(null);
    }

    private static String mapMetricToCategory(String metric) {
        if (!StringUtils.hasText(metric)) {
            return null;
        }
        return switch (metric.toUpperCase(Locale.ROOT)) {
            case "BP", "BLOOD_PRESSURE" -> "BLOOD_PRESSURE";
            case "FPG", "BLOOD_GLUCOSE", "GLUCOSE" -> "BLOOD_GLUCOSE";
            case "HABIT_ADHERENCE", "HABIT" -> "HABIT_ADHERENCE";
            default -> metric.toUpperCase(Locale.ROOT);
        };
    }

    private static String normalizeCategory(String category) {
        return mapMetricToCategory(category);
    }

    private static String categoryToCompatMetric(String category) {
        if (!StringUtils.hasText(category)) {
            return null;
        }
        return switch (category) {
            case "BLOOD_PRESSURE" -> CarePlanPhaseGoalsSupport.METRIC_BP;
            case "BLOOD_GLUCOSE" -> CarePlanPhaseGoalsSupport.METRIC_FPG;
            case "HABIT_ADHERENCE", "OTHER_HABIT" -> CarePlanPhaseGoalsSupport.METRIC_HABIT;
            default -> category;
        };
    }

    private static ObjectNode buildSpecFromFlat(JsonNode n, String category) {
        ObjectNode spec = JsonUtils.emptyObject();
        if ("BLOOD_PRESSURE".equals(category) || "BP".equals(category)) {
            spec.put("kind", "BLOOD_PRESSURE");
            copyIntIfPresent(n, spec, null, "sysMax");
            copyIntIfPresent(n, spec, null, "diaMax");
        } else if ("BLOOD_GLUCOSE".equals(category) || "FPG".equals(category)) {
            spec.put("kind", "BLOOD_GLUCOSE");
            spec.put("glucoseSlot", "FASTING");
            copyNum(n, spec, null, "min", "targetMin");
            copyNum(n, spec, null, "max", "targetMax");
            copyNum(n, spec, null, "target", "targetValue");
        } else {
            spec.put("kind", "SCALAR");
            copyNum(n, spec, null, "target", "targetValue");
            copyNum(n, spec, null, "min", "targetMin");
            copyNum(n, spec, null, "max", "targetMax");
        }
        copyNum(n, spec, null, "baseline", "baselineValue");
        String unit = text(n, "unit");
        if (StringUtils.hasText(unit)) {
            spec.put("unit", unit);
        }
        String display = text(n, "display");
        if (StringUtils.hasText(display)) {
            spec.put("display", display);
        }
        return spec;
    }

    private static void mirrorFlatFromSpec(ObjectNode item, ObjectNode spec) {
        if (spec == null) {
            return;
        }
        if (spec.has("unit")) {
            item.put("unit", spec.path("unit").asText());
        }
        if (spec.has("display")) {
            item.put("display", spec.path("display").asText());
        }
        copyNum(spec, item, item, "baselineValue", "baseline");
        copyNum(spec, item, item, "targetValue", "target");
        copyNum(spec, item, item, "targetMin", "min");
        copyNum(spec, item, item, "targetMax", "max");
        copyIntIfPresent(spec, item, item, "sysMax");
        copyIntIfPresent(spec, item, item, "diaMax");
    }

    private static ObjectNode downgradeCompatFlat(ObjectNode v9) {
        // 供旧 composeGoalSummary：把 V9 item 的 flat 字段凑成 V8 形态
        ObjectNode out = JsonUtils.emptyObject();
        if (v9.path("horizonDays").asInt(0) > 0) {
            out.put("horizonDays", v9.path("horizonDays").asInt());
        }
        copyText(v9, out, "horizonLabel");
        copyText(v9, out, "primaryMetric");
        ArrayNode items = out.putArray("items");
        for (JsonNode n : v9.path("items")) {
            if (n instanceof ObjectNode item && item.hasNonNull("metric")) {
                ObjectNode flat = JsonUtils.emptyObject();
                flat.put("metric", item.path("metric").asText());
                for (String f : List.of(
                        "display", "unit", "baseline", "target", "min", "max", "sysMax", "diaMax", "source")) {
                    if (item.has(f)) {
                        flat.set(f, item.get(f));
                    }
                }
                items.add(flat);
            }
        }
        return out;
    }

    private static String composeV9Summary(ObjectNode v9) {
        List<String> parts = new ArrayList<>();
        String horizon = text(v9, "horizonLabel");
        for (JsonNode n : v9.path("items")) {
            if (!(n instanceof ObjectNode item)) {
                continue;
            }
            if (!PRIORITY_CORE.equals(item.path("displayPriority").asText())
                    && parts.size() >= 2) {
                continue;
            }
            String name = item.path("goalName").asText("");
            if ("NEEDS_DATA".equals(item.path("valueStatus").asText())
                    || item.path("pendingDoctorConfirm").asBoolean(false)) {
                parts.add(name + "（监测中）");
                continue;
            }
            if (TYPE_BEHAVIOR.equals(item.path("goalType").asText())) {
                String desc = item.path("behaviorSpec").path("description").asText(null);
                parts.add(StringUtils.hasText(desc) ? desc : name);
            } else {
                ObjectNode spec = item.path("metricSpec").isObject()
                        ? (ObjectNode) item.path("metricSpec")
                        : JsonUtils.emptyObject();
                if (spec.has("targetValue")) {
                    parts.add(name + "→" + spec.path("targetValue").asText() + spec.path("unit").asText(""));
                } else if (spec.has("targetMin") && spec.has("targetMax")) {
                    parts.add(name + " " + spec.path("targetMin").asText() + "–" + spec.path("targetMax").asText());
                } else if (spec.has("sysMax") || spec.has("diaMax")) {
                    parts.add(name + " <" + spec.path("sysMax").asText("?") + "/" + spec.path("diaMax").asText("?"));
                } else {
                    parts.add(name);
                }
            }
            if (parts.size() >= 3) {
                break;
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        String body = String.join("；", parts);
        return StringUtils.hasText(horizon) ? horizon + "内" + body : body;
    }

    private static void copyText(JsonNode src, ObjectNode dest, String field) {
        String v = text(src, field);
        if (StringUtils.hasText(v)) {
            dest.put(field, v.trim());
        }
    }

    private static void copyNum(JsonNode src, ObjectNode spec, ObjectNode flat, String from, String to) {
        Double v = CarePlanPhaseGoalsSupport.asDouble(src.get(from));
        if (v == null && src.has(to)) {
            v = CarePlanPhaseGoalsSupport.asDouble(src.get(to));
        }
        if (v != null) {
            if (spec != null) {
                spec.put(to, v);
            }
            if (flat != null) {
                flat.put(from.equals("baselineValue") ? "baseline" : from.equals("targetValue") ? "target" : from.equals("targetMin") ? "min" : from.equals("targetMax") ? "max" : from, v);
            }
        }
    }

    private static void copyIntIfPresent(JsonNode src, ObjectNode spec, ObjectNode flat, String field) {
        Integer v = CarePlanPhaseGoalsSupport.asInt(src.get(field));
        if (v != null) {
            if (spec != null) {
                spec.put(field, v);
            }
            if (flat != null) {
                flat.put(field, v);
            }
        }
    }

    private static String text(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        if (v == null || v.isNull() || !v.isTextual()) {
            return null;
        }
        return v.asText();
    }

    private static String upper(String raw, String def) {
        if (!StringUtils.hasText(raw)) {
            return def;
        }
        return raw.trim().toUpperCase(Locale.ROOT);
    }
}
