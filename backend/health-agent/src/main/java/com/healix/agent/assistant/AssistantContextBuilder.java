package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.dto.InsightDto;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.service.AssistantAccessGuard;
import com.healix.core.assistant.service.InsightQueryService;
import com.healix.core.assistant.service.TrendSummaryService;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.assistant.support.AssistantNumbers;
import com.fasterxml.jackson.databind.JsonNode;
import com.healix.core.careplan.dto.CarePlanTodayDto;
import com.healix.core.careplan.dto.CarePlanTodayTaskDto;
import com.healix.core.careplan.service.CarePlanCheckinService;
import com.healix.core.careplan.support.CarePlanHealthGoalsIdSupport;
import com.healix.core.identity.service.IdentityService;
import com.healix.core.observation.dto.MetricViewDto;
import com.healix.core.observation.service.MetricService;
import com.healix.core.people.domain.PeopleProfile;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 按意图取结构化事实切片。数字全部来自领域服务 / 趋势摘要，不让模型发明。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AssistantContextBuilder {

    private final AssistantAccessGuard accessGuard;
    private final IdentityService identityService;
    private final TrendSummaryService trendSummaryService;
    private final CarePlanCheckinService checkinService;
    private final InsightQueryService insightQueryService;
    private final MetricService metricService;

    public AssistantFactSheet build(String accountId, String peopleId, AssistantIntentEnum intent) {
        boolean inCare = accessGuard.isInCare(peopleId);
        String tenantId = accessGuard.resolveTenantId(peopleId);
        LocalDateTime asOf = LocalDateTime.now(AssistantConstants.ZONE);

        AssistantFactSheet sheet = new AssistantFactSheet();
        sheet.setContextVersion(AssistantConstants.CONTEXT_VERSION);
        sheet.setPeopleId(peopleId);
        sheet.setAsOf(asOf);
        sheet.setServiceMode(inCare ? "CARE" : "FREE");
        sheet.setStaleAfterDays(AssistantConstants.STALE_AFTER_DAYS);

        Set<AssistantIntentEnum> need = intent == null ? EnumSet.of(AssistantIntentEnum.CHITCHAT) : EnumSet.of(intent);

        addProfile(sheet, peopleId, asOf);
        if (needMetrics(need)) {
            addTrends(sheet, accountId, peopleId, asOf);
        }
        if (need.contains(AssistantIntentEnum.STATUS)) {
            addInsights(sheet, accountId, peopleId, asOf);
        }
        if (needPlan(need)) {
            addPlan(sheet, tenantId, peopleId, inCare, asOf);
        }
        if (need.contains(AssistantIntentEnum.SERVICE)) {
            addServiceMode(sheet, inCare, asOf);
        }

        // 截断保护：事实过多时丢掉低优先级切片尾部
        truncateIfNeeded(sheet);
        return sheet;
    }

    private void addProfile(AssistantFactSheet sheet, String peopleId, LocalDateTime asOf) {
        AssistantFactSheet.Slice slice = newSlice("PROFILE", asOf);
        try {
            PeopleProfile p = identityService.requirePeople(peopleId);
            String name = StringUtils.hasText(p.getDisplayName()) ? p.getDisplayName().trim() : "家人";
            slice.getFacts()
                    .add(new EvidenceFact(
                            "profile.displayName", "称呼", name, null, asOf, "people_profile", peopleId));
            if (p.getGender() != null) {
                slice.getFacts()
                        .add(new EvidenceFact(
                                "profile.gender", "性别", p.getGender(), null, asOf, "people_profile", peopleId));
            }
            slice.setStatus(AssistantConstants.STATUS_OK);
        } catch (Exception e) {
            slice.setStatus(AssistantConstants.STATUS_ERROR);
            log.warn("assistant profile slice failed: {}", e.getMessage());
        }
        sheet.getSlices().add(slice);
    }

    private void addTrends(AssistantFactSheet sheet, String accountId, String peopleId, LocalDateTime asOf) {
        AssistantFactSheet.Slice slice = newSlice("TREND", asOf);
        try {
            List<TrendCardDto> cards =
                    trendSummaryService.summarizeOwned(accountId, peopleId, AssistantConstants.TREND_WINDOW_DAYS);
            int facts = 0;
            for (TrendCardDto c : cards) {
                if (c == null || AssistantConstants.STATUS_ERROR.equals(c.getStatus())) {
                    continue;
                }
                if (c.getLatest() == null && c.getSystolic() == null) {
                    continue;
                }
                if (AssistantConstants.METRIC_BLOOD_PRESSURE.equals(c.getMetric()) && c.getSystolic() != null) {
                    String pair = AssistantNumbers.plain(c.getSystolic())
                            + (c.getDiastolic() == null ? "" : "/" + AssistantNumbers.plain(c.getDiastolic()));
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "trend.bp.latest",
                                    "最近血压",
                                    pair,
                                    "mmHg",
                                    c.getLatestAt(),
                                    "vital_record",
                                    c.getLatestSourceId()));
                    facts++;
                } else if (c.getLatest() != null) {
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "trend." + c.getMetric() + ".latest",
                                    "最近" + c.getTitle(),
                                    AssistantNumbers.plain(c.getLatest()),
                                    c.getUnit(),
                                    c.getLatestAt(),
                                    sourceTable(c.getMetric()),
                                    c.getLatestSourceId()));
                    facts++;
                }
                if (c.isSufficient() && c.getDelta() != null) {
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "trend." + c.getMetric() + ".delta",
                                    c.getTitle() + "近7日变化",
                                    AssistantNumbers.plainSigned(c.getDelta()),
                                    c.getUnit(),
                                    asOf,
                                    sourceTable(c.getMetric()),
                                    null));
                    facts++;
                }
                if (c.getPointCount() > 0) {
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "trend." + c.getMetric() + ".points",
                                    c.getTitle() + "点数",
                                    String.valueOf(c.getPointCount()),
                                    null,
                                    asOf,
                                    sourceTable(c.getMetric()),
                                    null));
                }
                if (c.isStale()) {
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "trend." + c.getMetric() + ".stale",
                                    c.getTitle() + "时效",
                                    "较早的记录",
                                    null,
                                    c.getLatestAt(),
                                    sourceTable(c.getMetric()),
                                    null));
                }
            }
            slice.setStatus(facts == 0 ? AssistantConstants.STATUS_EMPTY : AssistantConstants.STATUS_OK);
        } catch (Exception e) {
            slice.setStatus(AssistantConstants.STATUS_ERROR);
            log.warn("assistant trend slice failed: {}", e.getMessage());
        }
        sheet.getSlices().add(slice);
    }

    private void addInsights(AssistantFactSheet sheet, String accountId, String peopleId, LocalDateTime asOf) {
        AssistantFactSheet.Slice slice = newSlice("INSIGHT", asOf);
        try {
            List<InsightDto> list = insightQueryService.listInsights(accountId, peopleId, "NEW,ACTIVE", 5);
            if (list.isEmpty()) {
                slice.setStatus(AssistantConstants.STATUS_EMPTY);
            } else {
                int i = 0;
                for (InsightDto in : list) {
                    slice.getFacts()
                            .add(new EvidenceFact(
                                    "insight." + (++i),
                                    in.title(),
                                    in.displayText(),
                                    null,
                                    asOf,
                                    "c_ai_insight",
                                    in.id()));
                }
                slice.setStatus(AssistantConstants.STATUS_OK);
            }
        } catch (Exception e) {
            slice.setStatus(AssistantConstants.STATUS_ERROR);
        }
        sheet.getSlices().add(slice);
    }

    private void addPlan(
            AssistantFactSheet sheet, String tenantId, String peopleId, boolean inCare, LocalDateTime asOf) {
        AssistantFactSheet.Slice goals = newSlice("GOALS", asOf);
        AssistantFactSheet.Slice plan = newSlice("PLAN_TODAY", asOf);
        if (!inCare || !StringUtils.hasText(tenantId)) {
            goals.setStatus(AssistantConstants.STATUS_EMPTY);
            plan.setStatus(AssistantConstants.STATUS_SKIPPED);
            sheet.getSlices().add(goals);
            sheet.getSlices().add(plan);
            return;
        }
        try {
            CarePlanTodayDto today =
                    checkinService.getPatientToday(tenantId, peopleId, LocalDate.now(AssistantConstants.ZONE));
            // B1：V9 healthGoals 为 {items:[...]} 对象，禁止再把顶层当数组或把 display 枚举当数值
            fillGoalsFacts(goals, today.getHealthGoals(), today.getGoalSummary(), today.getPlanId(), asOf);
            // B2：在 B1 原始事实之上追加体重进度派生事实（不覆盖 B1）
            appendWeightGoalProgressFacts(goals, today.getHealthGoals(), tenantId, peopleId, asOf);

            plan.getFacts()
                    .add(new EvidenceFact(
                            "plan.done",
                            "今日任务完成数",
                            String.valueOf(today.getDoneTasks()),
                            null,
                            asOf,
                            "care_plan_task_checkin",
                            null));
            plan.getFacts()
                    .add(new EvidenceFact(
                            "plan.total",
                            "今日任务总数",
                            String.valueOf(today.getTotalTasks()),
                            null,
                            asOf,
                            "care_plan_task",
                            null));
            if (today.getTasks() != null) {
                int n = 0;
                for (CarePlanTodayTaskDto t : today.getTasks()) {
                    if (t == null || "DONE".equalsIgnoreCase(t.getCheckinStatus())) {
                        continue;
                    }
                    if (++n > 5) {
                        break;
                    }
                    plan.getFacts()
                            .add(new EvidenceFact(
                                    "plan.task." + n,
                                    "未完成任务",
                                    t.getTitle() == null ? "任务" : t.getTitle(),
                                    null,
                                    asOf,
                                    "care_plan_task",
                                    t.getId()));
                }
            }
            plan.setStatus(today.getTotalTasks() <= 0 ? AssistantConstants.STATUS_EMPTY : AssistantConstants.STATUS_OK);
        } catch (Exception e) {
            goals.setStatus(AssistantConstants.STATUS_ERROR);
            plan.setStatus(AssistantConstants.STATUS_ERROR);
            log.warn("assistant plan slice failed: {}", e.getMessage());
        }
        sheet.getSlices().add(goals);
        sheet.getSlices().add(plan);
    }

    /**
     * B2：查询 14 天内最新有效体重，并将进度派生事实追加到 GOALS 切片（不覆盖 B1）。
     */
    void appendWeightGoalProgressFacts(
            AssistantFactSheet.Slice goals,
            JsonNode healthGoals,
            String tenantId,
            String peopleId,
            LocalDateTime asOf) {
        JsonNode items = resolveHealthGoalItems(healthGoals);
        if (items == null || !items.isArray() || items.isEmpty()) {
            return;
        }
        if (!hasEligibleWeightTarget(items)) {
            return;
        }
        Optional<LatestValidWeightSelector.WeightReading> current =
                resolveLatestValidWeight(tenantId, peopleId, asOf);
        appendWeightGoalProgressFacts(goals, healthGoals, current, asOf);
    }

    /**
     * B2 包可见入口：注入已校验体重读数，便于纯单测（不查库）。
     */
    static void appendWeightGoalProgressFacts(
            AssistantFactSheet.Slice goals,
            JsonNode healthGoals,
            Optional<LatestValidWeightSelector.WeightReading> currentOpt,
            LocalDateTime asOf) {
        JsonNode items = resolveHealthGoalItems(healthGoals);
        if (items == null || !items.isArray() || items.isEmpty() || goals == null) {
            return;
        }
        Optional<LatestValidWeightSelector.WeightReading> current =
                currentOpt == null ? Optional.empty() : currentOpt;

        // 本轮 B2 已占用的稳定 key：冲突目标跳过，不静默覆盖、不重复追加
        Set<String> claimedProgressKeys = new HashSet<>();

        for (JsonNode g : items) {
            if (g == null || g.isNull() || !g.isObject()) {
                continue;
            }
            if (!isEligibleWeightTarget(g)) {
                continue;
            }
            String key = resolveStableGoalKey(g);
            if (!StringUtils.hasText(key)) {
                log.warn("assistant B2 progress skip item without goalId/matchKey");
                continue;
            }
            if (!claimedProgressKeys.add(key)) {
                log.warn("assistant B2 progress skip duplicate stable key={}", key);
                continue;
            }

            String valueStatus = upper(firstText(g, "valueStatus", "OK"));
            String uiStatus = upper(firstText(g, "uiStatus", null));
            if ("NEEDS_DATA".equals(valueStatus) || "NEEDS_BASELINE".equals(uiStatus)) {
                addDerivedFact(goals, key, "missing", "进度缺失原因", "缺少阶段基线", asOf, key, null);
                continue;
            }

            Optional<String> goalUnit = LatestValidWeightSelector.normalizeWeightUnit(
                    firstText(g, "unit", metricSpecText(g, "unit")));
            if (goalUnit.isEmpty()) {
                addDerivedFact(goals, key, "missing", "进度缺失原因", "单位不一致", asOf, key, null);
                continue;
            }

            BigDecimal baseline = parseDecimal(firstNumeric(g, "baseline"));
            if (baseline == null) {
                baseline = parseDecimal(metricSpecText(g, "baselineValue"));
            }
            BigDecimal target = parseDecimal(firstNumeric(g, "target", "targetValue"));
            if (target == null) {
                target = parseDecimal(metricSpecText(g, "targetValue"));
            }
            if (baseline == null || target == null) {
                addDerivedFact(goals, key, "missing", "进度缺失原因", "缺少阶段基线", asOf, key, null);
                continue;
            }

            if (current.isEmpty()) {
                addDerivedFact(goals, key, "missing", "进度缺失原因", "近期没有体重记录", asOf, key, null);
                continue;
            }

            LatestValidWeightSelector.WeightReading reading = current.get();
            Optional<GoalProgressCalculator.Result> calc = GoalProgressCalculator.calculate(
                    new GoalProgressCalculator.Input(baseline, target, reading.valueKg()));
            if (calc.isEmpty()) {
                addDerivedFact(goals, key, "missing", "进度缺失原因", "无法计算进度", asOf, key, null);
                continue;
            }
            writeProgressFacts(goals, key, calc.get(), reading, asOf);
        }

        if (!goals.getFacts().isEmpty()
                && (goals.getStatus() == null
                        || AssistantConstants.STATUS_EMPTY.equals(goals.getStatus()))) {
            goals.setStatus(AssistantConstants.STATUS_OK);
        }
    }

    private Optional<LatestValidWeightSelector.WeightReading> resolveLatestValidWeight(
            String tenantId, String peopleId, LocalDateTime asOf) {
        if (!StringUtils.hasText(tenantId) || !StringUtils.hasText(peopleId) || asOf == null) {
            return Optional.empty();
        }
        try {
            // to 含未来 5 分钟容忍上界，再由 selector 跳过更晚的异常记录
            LocalDateTime from = asOf.minusDays(LatestValidWeightSelector.WINDOW_DAYS);
            LocalDateTime to = asOf.plusMinutes(LatestValidWeightSelector.FUTURE_TOLERANCE_MINUTES);
            List<MetricViewDto> rows = metricService.listWeightForGoalProgress(tenantId, peopleId, from, to);
            List<LatestValidWeightSelector.WeightCandidate> candidates = new ArrayList<>(rows.size());
            for (MetricViewDto row : rows) {
                if (row == null) {
                    continue;
                }
                candidates.add(new LatestValidWeightSelector.SimpleCandidate(
                        row.value(), row.unit(), row.recordedAt(), row.id()));
            }
            return LatestValidWeightSelector.selectLatestValid(candidates, asOf);
        } catch (Exception e) {
            log.warn("assistant B2 weight lookup failed: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static boolean hasEligibleWeightTarget(JsonNode items) {
        for (JsonNode g : items) {
            if (isEligibleWeightTarget(g)) {
                return true;
            }
        }
        return false;
    }

    /** OUTCOME + TARGET + WEIGHT + 非 pending。RANGE 即使有 target 字段也不参与。 */
    static boolean isEligibleWeightTarget(JsonNode g) {
        if (g == null || !g.isObject()) {
            return false;
        }
        if (g.path("pendingDoctorConfirm").asBoolean(false)) {
            return false;
        }
        String goalType = upper(firstText(g, "goalType", "OUTCOME"));
        if (!"OUTCOME".equals(goalType)) {
            return false;
        }
        String display = resolveDisplay(g);
        if (!"TARGET".equals(display)) {
            return false;
        }
        String category = upper(firstText(g, "goalCategory", firstText(g, "metric", "")));
        return "WEIGHT".equals(category);
    }

    private static void writeProgressFacts(
            AssistantFactSheet.Slice goals,
            String key,
            GoalProgressCalculator.Result result,
            LatestValidWeightSelector.WeightReading reading,
            LocalDateTime asOf) {
        String sourceId = "goal:" + key + "|vital:" + (reading.sourceId() == null ? "" : reading.sourceId());
        addDerivedFact(
                goals,
                key,
                "current",
                "当前体重",
                AssistantNumbers.plain(result.current()),
                asOf,
                sourceId,
                "kg");
        addDerivedFact(
                goals,
                key,
                "currentAt",
                "当前体重记录时间",
                reading.recordedAt() == null ? "" : reading.recordedAt().toString(),
                asOf,
                sourceId,
                null);
        addDerivedFact(
                goals,
                key,
                "direction",
                "目标方向",
                result.direction().name(),
                asOf,
                sourceId,
                null);

        if (result.direction() == GoalProgressCalculator.Direction.MAINTAIN) {
            if (result.drift() != null) {
                addDerivedFact(
                        goals,
                        key,
                        "drift",
                        "与目标偏差(kg) abs(C-T)",
                        AssistantNumbers.plain(result.drift()),
                        asOf,
                        sourceId,
                        "kg");
            }
            return;
        }

        if (result.progressPct() != null) {
            String formula = result.direction() == GoalProgressCalculator.Direction.LOSE
                    ? "clamp(round(max(0,B-C)/max(0.1,B-T)*100))"
                    : "clamp(round(max(0,C-B)/max(0.1,T-B)*100))";
            addDerivedFact(
                    goals,
                    key,
                    "progressPct",
                    "进度百分比 " + formula,
                    String.valueOf(result.progressPct()),
                    asOf,
                    sourceId,
                    "%");
        }
        if (result.remaining() != null) {
            addDerivedFact(
                    goals,
                    key,
                    "remaining",
                    "距目标剩余(kg)",
                    AssistantNumbers.plain(result.remaining()),
                    asOf,
                    sourceId,
                    "kg");
        }
        if (result.reached() != null) {
            addDerivedFact(
                    goals,
                    key,
                    "reached",
                    "是否达标",
                    result.reached() ? "true" : "false",
                    asOf,
                    sourceId,
                    null);
        }
    }

    private static void addDerivedFact(
            AssistantFactSheet.Slice goals,
            String key,
            String field,
            String label,
            String value,
            LocalDateTime asOf,
            String sourceId,
            String unit) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        String factId = "goal." + key + "." + field;
        // 禁止同 factId 重复追加；亦不覆盖切片中已有事实（含 B1 原始事实）
        if (goals.getFacts().stream().anyMatch(f -> f != null && factId.equals(f.factId()))) {
            log.warn("assistant B2 skip duplicate factId={}", factId);
            return;
        }
        goals.getFacts()
                .add(new EvidenceFact(
                        factId,
                        label,
                        value.trim(),
                        unit,
                        asOf,
                        GoalProgressCalculator.SOURCE_TABLE,
                        sourceId));
    }

    private static BigDecimal parseDecimal(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        try {
            return new BigDecimal(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * B1：从 V9 healthGoals 写入 GOALS 原始事实（不算进度）。
     * <p>稳定 ID：{@code goal.{goalId|matchKey}.{field}}；无稳定键则跳过并 WARN。
     */
    static void fillGoalsFacts(
            AssistantFactSheet.Slice goals,
            JsonNode healthGoals,
            String goalSummary,
            String planId,
            LocalDateTime asOf) {
        JsonNode items = resolveHealthGoalItems(healthGoals);
        if (items == null || !items.isArray() || items.isEmpty()) {
            if (StringUtils.hasText(goalSummary)) {
                goals.getFacts()
                        .add(new EvidenceFact(
                                "goals.summary",
                                "目标摘要",
                                goalSummary.trim(),
                                null,
                                asOf,
                                "care_plan",
                                planId));
                goals.setStatus(AssistantConstants.STATUS_OK);
            } else {
                goals.setStatus(AssistantConstants.STATUS_EMPTY);
            }
            return;
        }

        boolean anyPending = false;
        for (JsonNode g : items) {
            if (g == null || g.isNull() || !g.isObject()) {
                continue;
            }
            if (g.path("pendingDoctorConfirm").asBoolean(false)) {
                anyPending = true;
                String key = resolveStableGoalKey(g);
                if (StringUtils.hasText(key)) {
                    addGoalFact(goals, key, "pending", "目标确认状态", "PENDING_DOCTOR", null, asOf, key);
                    String name = firstText(g, "goalName", "健康目标");
                    addGoalFact(goals, key, "name", "目标名称", name, null, asOf, key);
                }
                continue;
            }

            String key = resolveStableGoalKey(g);
            if (!StringUtils.hasText(key)) {
                log.warn("assistant goals skip item without goalId/matchKey peoplePlan={}", planId);
                continue;
            }

            String goalType = upper(firstText(g, "goalType", "OUTCOME"));
            String display = resolveDisplay(g);
            String name = firstText(g, "goalName", "健康目标");
            String category = firstText(g, "goalCategory", firstText(g, "metric", null));
            String unit = firstText(g, "unit", metricSpecText(g, "unit"));

            addGoalFact(goals, key, "name", "目标名称", name, null, asOf, key);
            addGoalFact(goals, key, "goalType", "目标类型", goalType, null, asOf, key);
            if (StringUtils.hasText(category)) {
                addGoalFact(goals, key, "category", "目标类目", category, null, asOf, key);
            }
            if (StringUtils.hasText(display)) {
                addGoalFact(goals, key, "display", "展示类型", display, null, asOf, key);
            }

            if ("BEHAVIOR".equals(goalType)) {
                JsonNode bs = g.get("behaviorSpec");
                if (bs != null && bs.isObject()) {
                    String behaviorType = textNode(bs, "behaviorType");
                    if (StringUtils.hasText(behaviorType)) {
                        addGoalFact(goals, key, "behaviorType", "行为类型", behaviorType, null, asOf, key);
                    }
                    String criteria = textNode(bs, "successCriteria");
                    if (StringUtils.hasText(criteria)) {
                        addGoalFact(goals, key, "successCriteria", "成功标准", criteria, null, asOf, key);
                    }
                    String desc = textNode(bs, "description");
                    if (StringUtils.hasText(desc)) {
                        addGoalFact(goals, key, "behaviorDesc", "行为说明", desc, null, asOf, key);
                    }
                }
                continue;
            }

            // OUTCOME：按 display 区分 TARGET / RANGE；数值来自字段本身，绝不使用 display 枚举当 value
            if ("RANGE".equals(display)) {
                String min = firstNumeric(g, "min", "targetMin");
                if (min == null) {
                    min = metricSpecText(g, "targetMin");
                }
                String max = firstNumeric(g, "max", "targetMax");
                if (max == null) {
                    max = metricSpecText(g, "targetMax");
                }
                if (StringUtils.hasText(min)) {
                    addGoalFact(goals, key, "min", name + "下限", min, unit, asOf, key);
                }
                if (StringUtils.hasText(max)) {
                    addGoalFact(goals, key, "max", name + "上限", max, unit, asOf, key);
                }
            } else {
                // TARGET（默认）及其他非 RANGE：写 baseline / target
                String baseline = firstNumeric(g, "baseline");
                if (baseline == null) {
                    baseline = metricSpecText(g, "baselineValue");
                }
                String target = firstNumeric(g, "target", "targetValue");
                if (target == null) {
                    target = metricSpecText(g, "targetValue");
                }
                if (StringUtils.hasText(baseline)) {
                    addGoalFact(goals, key, "baseline", name + "基线", baseline, unit, asOf, key);
                }
                if (StringUtils.hasText(target)) {
                    addGoalFact(goals, key, "target", name + "目标", target, unit, asOf, key);
                }
                // 血压等特殊上限：有则附加，仍属原始事实、非进度
                String sysMax = firstNumeric(g, "sysMax");
                if (sysMax == null) {
                    sysMax = metricSpecText(g, "sysMax");
                }
                String diaMax = firstNumeric(g, "diaMax");
                if (diaMax == null) {
                    diaMax = metricSpecText(g, "diaMax");
                }
                if (StringUtils.hasText(sysMax)) {
                    addGoalFact(goals, key, "sysMax", name + "收缩压上限", sysMax, unit != null ? unit : "mmHg", asOf, key);
                }
                if (StringUtils.hasText(diaMax)) {
                    addGoalFact(goals, key, "diaMax", name + "舒张压上限", diaMax, unit != null ? unit : "mmHg", asOf, key);
                }
            }
            if (StringUtils.hasText(unit)) {
                addGoalFact(goals, key, "unit", name + "单位", unit, null, asOf, key);
            }
        }

        if (anyPending && goals.getFacts().isEmpty()) {
            goals.getFacts()
                    .add(new EvidenceFact(
                            "goals.pending",
                            "目标状态",
                            "目标还在确认中，先按监测/打卡任务执行",
                            null,
                            asOf,
                            "care_plan",
                            planId));
        }
        goals.setStatus(goals.getFacts().isEmpty() ? AssistantConstants.STATUS_EMPTY : AssistantConstants.STATUS_OK);
    }

    /** 解析 V9 object.items；兼容误传顶层数组的历史形状。 */
    static JsonNode resolveHealthGoalItems(JsonNode healthGoals) {
        if (healthGoals == null || healthGoals.isNull()) {
            return null;
        }
        if (healthGoals.isArray()) {
            return healthGoals;
        }
        if (healthGoals.isObject()) {
            JsonNode items = healthGoals.get("items");
            return items != null && items.isArray() ? items : null;
        }
        return null;
    }

    static String resolveStableGoalKey(JsonNode item) {
        String goalId = firstText(item, "goalId", null);
        if (StringUtils.hasText(goalId)) {
            return goalId.trim();
        }
        String matchKey = firstText(item, "matchKey", null);
        if (StringUtils.hasText(matchKey)) {
            return matchKey.trim();
        }
        String derived = CarePlanHealthGoalsIdSupport.goalMatchKey(item);
        return StringUtils.hasText(derived) ? derived : null;
    }

    private static void addGoalFact(
            AssistantFactSheet.Slice goals,
            String key,
            String field,
            String label,
            String value,
            String unit,
            LocalDateTime asOf,
            String sourceId) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        goals.getFacts()
                .add(new EvidenceFact(
                        "goal." + key + "." + field,
                        label,
                        value.trim(),
                        unit,
                        asOf,
                        "people_health_goal",
                        sourceId));
    }

    private static String resolveDisplay(JsonNode g) {
        String d = firstText(g, "display", null);
        if (!StringUtils.hasText(d) && g.path("metricSpec").isObject()) {
            d = textNode(g.get("metricSpec"), "display");
        }
        return StringUtils.hasText(d) ? d.trim().toUpperCase(Locale.ROOT) : "TARGET";
    }

    private static String metricSpecText(JsonNode g, String field) {
        JsonNode spec = g.get("metricSpec");
        if (spec == null || !spec.isObject()) {
            return null;
        }
        return numericOrText(spec.get(field));
    }

    private static String firstNumeric(JsonNode g, String... fields) {
        for (String f : fields) {
            String got = numericOrText(g.get(f));
            if (StringUtils.hasText(got) && got.matches("-?\\d+(?:\\.\\d+)?")) {
                return got;
            }
        }
        return null;
    }

    /** 数字写入事实表时与 AssistantNumbers 口径一致（80.0 → 80）。 */
    private static String numericOrText(JsonNode v) {
        if (v == null || v.isNull()) {
            return null;
        }
        if (v.isNumber()) {
            return AssistantNumbers.plain(v.decimalValue());
        }
        if (v.isTextual() && StringUtils.hasText(v.asText())) {
            String t = v.asText().trim();
            if (t.matches("-?\\d+(?:\\.\\d+)?")) {
                try {
                    return AssistantNumbers.plain(new java.math.BigDecimal(t));
                } catch (NumberFormatException ignored) {
                    return t;
                }
            }
            return t;
        }
        return null;
    }

    private static String firstText(JsonNode n, String field, String fallback) {
        if (n == null || n.isNull()) {
            return fallback;
        }
        String t = textNode(n, field);
        return StringUtils.hasText(t) ? t : fallback;
    }

    private static String textNode(JsonNode n, String field) {
        if (n == null) {
            return null;
        }
        JsonNode v = n.get(field);
        if (v == null || v.isNull() || !StringUtils.hasText(v.asText())) {
            return null;
        }
        return v.asText().trim();
    }

    private static String upper(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    private void addServiceMode(AssistantFactSheet sheet, boolean inCare, LocalDateTime asOf) {
        AssistantFactSheet.Slice slice = newSlice("SERVICE", asOf);
        slice.getFacts()
                .add(new EvidenceFact(
                        "service.inCare",
                        "在管状态",
                        inCare ? "已入组" : "未入组",
                        null,
                        asOf,
                        "people_org_membership",
                        null));
        slice.setStatus(AssistantConstants.STATUS_OK);
        sheet.getSlices().add(slice);
    }

    private static boolean needMetrics(Set<AssistantIntentEnum> need) {
        return need.contains(AssistantIntentEnum.STATUS)
                || need.contains(AssistantIntentEnum.GOAL)
                || need.contains(AssistantIntentEnum.EXERCISE)
                || need.contains(AssistantIntentEnum.DIET)
                || need.contains(AssistantIntentEnum.SLEEP)
                || need.contains(AssistantIntentEnum.CHITCHAT)
                || need.contains(AssistantIntentEnum.PLAN);
    }

    private static boolean needPlan(Set<AssistantIntentEnum> need) {
        return need.contains(AssistantIntentEnum.GOAL)
                || need.contains(AssistantIntentEnum.PLAN)
                || need.contains(AssistantIntentEnum.EXERCISE)
                || need.contains(AssistantIntentEnum.DIET)
                || need.contains(AssistantIntentEnum.STATUS);
    }

    private static AssistantFactSheet.Slice newSlice(String code, LocalDateTime asOf) {
        AssistantFactSheet.Slice s = new AssistantFactSheet.Slice();
        s.setCode(code);
        s.setAsOf(asOf);
        s.setFacts(new ArrayList<>());
        return s;
    }

    private static String sourceTable(String metric) {
        if (AssistantConstants.METRIC_SLEEP.equals(metric)) {
            return "sleep_log";
        }
        if (AssistantConstants.METRIC_EXERCISE.equals(metric)) {
            return "exercise_session";
        }
        return "vital_record";
    }

    private static String text(JsonNode n, String field, String fallback) {
        JsonNode v = n.get(field);
        if (v == null || v.isNull() || !StringUtils.hasText(v.asText())) {
            return fallback;
        }
        return v.asText().trim();
    }

    private static void truncateIfNeeded(AssistantFactSheet sheet) {
        int chars = 0;
        for (AssistantFactSheet.Slice s : sheet.getSlices()) {
            for (EvidenceFact f : s.getFacts()) {
                if (f != null && f.value() != null) {
                    chars += f.value().length();
                }
            }
        }
        if (chars <= 6000) {
            return;
        }
        sheet.setTruncated(true);
        // 从后往前砍非 PROFILE 切片的事实
        for (int i = sheet.getSlices().size() - 1; i >= 0 && chars > 6000; i--) {
            AssistantFactSheet.Slice s = sheet.getSlices().get(i);
            if ("PROFILE".equals(s.getCode())) {
                continue;
            }
            while (!s.getFacts().isEmpty() && chars > 6000) {
                EvidenceFact last = s.getFacts().remove(s.getFacts().size() - 1);
                if (last != null && last.value() != null) {
                    chars -= last.value().length();
                }
            }
        }
    }
}
