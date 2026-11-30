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
import com.healix.core.identity.service.IdentityService;
import com.healix.core.people.domain.PeopleProfile;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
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
                                    AssistantNumbers.plain(c.getDelta()),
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
            JsonNode hg = today.getHealthGoals();
            if (hg == null || hg.isNull() || !hg.isArray() || hg.isEmpty()) {
                if (StringUtils.hasText(today.getGoalSummary())) {
                    goals.getFacts()
                            .add(new EvidenceFact(
                                    "goals.summary",
                                    "目标摘要",
                                    today.getGoalSummary(),
                                    null,
                                    asOf,
                                    "care_plan",
                                    today.getPlanId()));
                    goals.setStatus(AssistantConstants.STATUS_OK);
                } else {
                    goals.setStatus(AssistantConstants.STATUS_EMPTY);
                }
            } else {
                int i = 0;
                boolean anyPending = false;
                for (JsonNode g : hg) {
                    if (g == null || g.isNull()) {
                        continue;
                    }
                    if (g.path("pendingDoctorConfirm").asBoolean(false)) {
                        anyPending = true;
                        continue; // C 端已 strip 拟定靶；若仍带标记则不展示具体靶值
                    }
                    String label = text(g, "goalName", "健康目标");
                    String val = text(g, "display", label);
                    String unit = text(g, "unit", null);
                    String goalId = text(g, "goalId", null);
                    goals.getFacts()
                            .add(new EvidenceFact(
                                    "goal." + (++i),
                                    label,
                                    val,
                                    unit,
                                    asOf,
                                    "people_health_goal",
                                    goalId));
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
                                    today.getPlanId()));
                }
                goals.setStatus(goals.getFacts().isEmpty() ? AssistantConstants.STATUS_EMPTY : AssistantConstants.STATUS_OK);
            }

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
