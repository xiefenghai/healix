package com.healix.core.assistant.service;

import com.healix.common.exception.BusinessException;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.assistant.support.MetricReferenceRanges;
import com.healix.core.exercise.dto.ExerciseSessionDto;
import com.healix.core.exercise.service.ExerciseRecordService;
import com.healix.core.observation.dto.MetricViewDto;
import com.healix.core.observation.service.MetricService;
import com.healix.core.sleep.dto.SleepDayDto;
import com.healix.core.sleep.service.SleepLogService;
import com.healix.core.vitals.enums.MetricTypeEnum;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 近 7 / 30 天（上海日历）趋势摘要：体重、血压、血糖、BMI、睡眠、运动。
 *
 * <p>数字全部由后端用已入库数据算出；点数少于 2 不给方向；最近一条早于 14 天标 stale。
 * 首页、洞察规则、对话事实表共用同一份计算，避免多套趋势算法。
 * 只调用现有领域服务（MetricService / SleepLogService / ExerciseRecordService），不复制 SQL。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class TrendSummaryService {

    /** 每个指标窗内最多取的点数（与现有列表 limit 同量级） */
    private static final int MAX_POINTS = 30;
    /** 睡眠页趋势只有 14 天 */
    private static final int SLEEP_MAX_DAYS = 14;

    private final MetricService metricService;
    private final SleepLogService sleepLogService;
    private final ExerciseRecordService exerciseRecordService;
    private final AssistantAccessGuard accessGuard;

    /** 对外入口：先校验账号—就诊人归属，再解析租户计算。 */
    public List<TrendCardDto> summarizeOwned(String accountId, String peopleId, int windowDays) {
        accessGuard.assertOwned(accountId, peopleId);
        return summarize(accessGuard.resolveTenantId(peopleId), peopleId, windowDays);
    }

    /**
     * 内部入口：调用方已完成归属校验。
     *
     * @param tenantId 家庭租户；为空时全部卡片 EMPTY（不跨租户搜索，也不抛「尚未关联机构」）
     */
    public List<TrendCardDto> summarize(String tenantId, String peopleId, int windowDays) {
        if (windowDays != 7 && windowDays != 30) {
            throw new BusinessException(400, "windowDays 只允许 7 或 30");
        }
        LocalDate today = LocalDate.now(AssistantConstants.ZONE);
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        LocalDateTime from = today.minusDays(windowDays - 1L).atStartOfDay();
        LocalDateTime to = today.plusDays(1).atStartOfDay().minusSeconds(1);

        List<TrendCardDto> cards = new ArrayList<>();
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_WEIGHT, "体重", "kg", "/health"), tenantId, c ->
                fillWeight(c, tenantId, peopleId, from, to, now)));
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_BLOOD_PRESSURE, "血压", "mmHg", "/health"), tenantId, c ->
                fillBloodPressure(c, tenantId, peopleId, from, to, now)));
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_BLOOD_GLUCOSE, "血糖", "mmol/L", "/health"), tenantId, c ->
                fillGlucose(c, tenantId, peopleId, from, to, now)));
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_BMI, "BMI", "kg/m²", "/health"), tenantId, c ->
                fillBmi(c, tenantId, peopleId, now)));
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_SLEEP, "睡眠", "分钟", "/sleep"), tenantId, c ->
                fillSleep(c, tenantId, peopleId, today, windowDays, now)));
        cards.add(guarded(emptyCard(AssistantConstants.METRIC_EXERCISE, "运动", "分钟", "/exercise"), tenantId, c ->
                fillExercise(c, tenantId, peopleId, today, windowDays, now)));
        return cards;
    }

    // ------------------------------------------------------------------ 各卡

    private void fillWeight(
            TrendCardDto c, String tenantId, String peopleId, LocalDateTime from, LocalDateTime to, LocalDateTime now) {
        List<MetricViewDto> rows = series(tenantId, peopleId, MetricTypeEnum.WEIGHT, from, to);
        List<TrendCardDto.Point> pts = new ArrayList<>();
        for (MetricViewDto r : rows) {
            pts.add(new TrendCardDto.Point(r.recordedAt(), r.value(), null, r.id()));
        }
        fillScalar(c, pts, 1, now);
        if (pts.isEmpty()) {
            fillLatestOverall(c, latestOverall(tenantId, peopleId, MetricTypeEnum.WEIGHT), now);
        }
    }

    private void fillBloodPressure(
            TrendCardDto c, String tenantId, String peopleId, LocalDateTime from, LocalDateTime to, LocalDateTime now) {
        List<MetricViewDto> sys = series(tenantId, peopleId, MetricTypeEnum.BLOOD_PRESSURE_SYS, from, to);
        List<MetricViewDto> dia = series(tenantId, peopleId, MetricTypeEnum.BLOOD_PRESSURE_DIA, from, to);
        List<TrendCardDto.Point> pts = pairBloodPressure(sys, dia);
        fillScalar(c, pts, 0, now);
        if (pts.isEmpty()) {
            MetricViewDto s = latestOverall(tenantId, peopleId, MetricTypeEnum.BLOOD_PRESSURE_SYS);
            MetricViewDto d = latestOverall(tenantId, peopleId, MetricTypeEnum.BLOOD_PRESSURE_DIA);
            fillLatestOverall(c, s, now);
            if (s != null) {
                c.setSystolic(s.value());
                boolean samePair = d != null
                        && (s.groupId() == null || d.groupId() == null || s.groupId().equals(d.groupId()));
                c.setDiastolic(samePair ? d.value() : null);
                c.setRefFlag(MetricReferenceRanges.flagBloodPressure(c.getSystolic(), c.getDiastolic()));
            }
            return;
        }
        TrendCardDto.Point last = pts.get(pts.size() - 1);
        c.setSystolic(last.value());
        c.setDiastolic(last.value2());
        c.setRefFlag(MetricReferenceRanges.flagBloodPressure(last.value(), last.value2()));
        if (pts.size() >= 2) {
            c.setDiastolicDelta(last.value2().subtract(pts.get(0).value2()));
        }
    }

    private void fillGlucose(
            TrendCardDto c, String tenantId, String peopleId, LocalDateTime from, LocalDateTime to, LocalDateTime now) {
        List<MetricViewDto> rows = series(tenantId, peopleId, MetricTypeEnum.BLOOD_GLUCOSE, from, to);
        if (rows.isEmpty()) {
            fillScalar(c, List.of(), 1, now);
            MetricViewDto latest = latestOverall(tenantId, peopleId, MetricTypeEnum.BLOOD_GLUCOSE);
            fillLatestOverall(c, latest, now);
            if (latest != null) {
                c.setMealContext(mealOf(latest));
                c.setRefFlag(MetricReferenceRanges.flagGlucose(latest.value(), c.getMealContext()));
            }
            return;
        }
        MetricViewDto last = rows.get(rows.size() - 1);
        String meal = mealOf(last);
        List<TrendCardDto.Point> all = new ArrayList<>();
        List<TrendCardDto.Point> sameMeal = new ArrayList<>();
        for (MetricViewDto r : rows) {
            TrendCardDto.Point p = new TrendCardDto.Point(r.recordedAt(), r.value(), null, r.id());
            all.add(p);
            // 不同餐次的血糖不可直接比方向：方向与差值只在与最近一次同餐次的点之间算
            if (java.util.Objects.equals(MetricReferenceRanges.normalizeMeal(mealOf(r)), MetricReferenceRanges.normalizeMeal(meal))) {
                sameMeal.add(p);
            }
        }
        fillScalar(c, sameMeal, 1, now);
        c.setPoints(all);
        c.setPointCount(all.size());
        c.setMealContext(meal);
        c.setRefFlag(MetricReferenceRanges.flagGlucose(last.value(), meal));
    }

    private void fillBmi(TrendCardDto c, String tenantId, String peopleId, LocalDateTime now) {
        MetricViewDto weight = latestOverall(tenantId, peopleId, MetricTypeEnum.WEIGHT);
        MetricViewDto height = latestOverall(tenantId, peopleId, MetricTypeEnum.HEIGHT);
        c.setDirection(AssistantConstants.DIR_UNKNOWN);
        if (weight == null || height == null || height.value() == null || height.value().signum() <= 0) {
            c.setStatus(AssistantConstants.STATUS_EMPTY);
            if (weight != null) {
                c.setWeightKg(weight.value());
                c.setWeightAt(weight.recordedAt());
            }
            if (height != null) {
                c.setHeightCm(height.value());
                c.setHeightAt(height.recordedAt());
            }
            return;
        }
        double m = height.value().doubleValue() / 100.0;
        BigDecimal bmi = BigDecimal.valueOf(weight.value().doubleValue() / (m * m)).setScale(1, RoundingMode.HALF_UP);
        c.setLatest(bmi);
        c.setLatestAt(weight.recordedAt().isAfter(height.recordedAt()) ? weight.recordedAt() : height.recordedAt());
        c.setWeightKg(weight.value());
        c.setWeightAt(weight.recordedAt());
        c.setHeightCm(height.value());
        c.setHeightAt(height.recordedAt());
        c.setPointCount(1);
        c.setSufficient(true);
        // BMI 依赖体重，以体重观测时间判断是否陈旧
        c.setStale(isStale(weight.recordedAt(), now));
        c.setRefFlag(MetricReferenceRanges.flagBmi(bmi));
        c.setStatus(AssistantConstants.STATUS_OK);
    }

    /**
     * 睡眠：取睡眠页同一份「按天合计时长」趋势（sleepLogService.day），保证与睡眠页一致。
     * 睡眠页最多 14 天，选 30 天窗时也只有 14 天数据。
     */
    private void fillSleep(
            TrendCardDto c, String tenantId, String peopleId, LocalDate today, int windowDays, LocalDateTime now) {
        SleepDayDto day = sleepLogService.day(tenantId, peopleId, today);
        LocalDate windowStart = today.minusDays(Math.min(windowDays, SLEEP_MAX_DAYS) - 1L);
        List<TrendCardDto.Point> pts = new ArrayList<>();
        if (day.getTrend() != null) {
            for (SleepDayDto.TrendPoint p : day.getTrend()) {
                if (p.getDate() == null || p.getDurationMin() == null || p.getDate().isBefore(windowStart)) {
                    continue;
                }
                pts.add(new TrendCardDto.Point(
                        p.getDate().atStartOfDay(), BigDecimal.valueOf(p.getDurationMin()), null, null));
            }
        }
        pts.sort(java.util.Comparator.comparing(TrendCardDto.Point::at));
        fillScalar(c, pts, 0, now);
    }

    private void fillExercise(
            TrendCardDto c, String tenantId, String peopleId, LocalDate today, int windowDays, LocalDateTime now) {
        LocalDate from = today.minusDays(windowDays - 1L);
        List<ExerciseSessionDto> sessions = exerciseRecordService.list(tenantId, peopleId, from, today, true);
        Map<LocalDate, Integer> byDay = new TreeMap<>();
        for (ExerciseSessionDto s : sessions) {
            if (s.getExerciseDate() == null || s.getDurationMin() == null) {
                continue;
            }
            byDay.merge(s.getExerciseDate(), s.getDurationMin(), Integer::sum);
        }
        List<TrendCardDto.Point> pts = new ArrayList<>();
        int total = 0;
        for (Map.Entry<LocalDate, Integer> e : byDay.entrySet()) {
            pts.add(new TrendCardDto.Point(e.getKey().atStartOfDay(), BigDecimal.valueOf(e.getValue()), null, null));
            total += e.getValue();
        }
        fillScalar(c, pts, 0, now);
        c.setTotal(BigDecimal.valueOf(total));
    }

    // ------------------------------------------------------------------ 公共计算

    /** 标量序列（升序）：点数、最新、首尾差、方向、均值/极值。 */
    private static void fillScalar(TrendCardDto c, List<TrendCardDto.Point> pts, int scale, LocalDateTime now) {
        c.setPoints(new ArrayList<>(pts));
        c.setPointCount(pts.size());
        c.setSufficient(pts.size() >= 2);
        c.setDirection(AssistantConstants.DIR_UNKNOWN);
        if (pts.isEmpty()) {
            c.setStatus(AssistantConstants.STATUS_EMPTY);
            return;
        }
        TrendCardDto.Point first = pts.get(0);
        TrendCardDto.Point last = pts.get(pts.size() - 1);
        c.setLatest(last.value());
        c.setLatestAt(last.at());
        c.setLatestSourceId(last.sourceId());
        c.setStale(isStale(last.at(), now));
        c.setStatus(AssistantConstants.STATUS_OK);
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal min = null;
        BigDecimal max = null;
        for (TrendCardDto.Point p : pts) {
            sum = sum.add(p.value());
            min = min == null || p.value().compareTo(min) < 0 ? p.value() : min;
            max = max == null || p.value().compareTo(max) > 0 ? p.value() : max;
        }
        c.setAvg(sum.divide(BigDecimal.valueOf(pts.size()), Math.max(scale, 1), RoundingMode.HALF_UP));
        c.setMin(min);
        c.setMax(max);
        if (pts.size() >= 2) {
            BigDecimal delta = last.value().subtract(first.value()).setScale(Math.max(scale, 0), RoundingMode.HALF_UP);
            c.setDelta(delta);
            c.setDirection(delta.signum() > 0
                    ? AssistantConstants.DIR_UP
                    : delta.signum() < 0 ? AssistantConstants.DIR_DOWN : AssistantConstants.DIR_FLAT);
        }
    }

    /** 窗内没有点时，用全量最近一条回填 latest 与 stale，让「较早的记录」能被表达。 */
    private static void fillLatestOverall(TrendCardDto c, MetricViewDto latest, LocalDateTime now) {
        if (latest == null) {
            return;
        }
        c.setLatest(latest.value());
        c.setLatestAt(latest.recordedAt());
        c.setLatestSourceId(latest.id());
        c.setStale(isStale(latest.recordedAt(), now));
        c.setStatus(AssistantConstants.STATUS_OK);
    }

    private static boolean isStale(LocalDateTime observedAt, LocalDateTime now) {
        return observedAt != null && observedAt.isBefore(now.minusDays(AssistantConstants.STALE_AFTER_DAYS));
    }

    /** 血压成对：按 group_id 配收缩压与舒张压；没有 group_id 时按同一记录时间配。 */
    private static List<TrendCardDto.Point> pairBloodPressure(List<MetricViewDto> sys, List<MetricViewDto> dia) {
        Map<String, MetricViewDto> diaByKey = new HashMap<>();
        for (MetricViewDto d : dia) {
            diaByKey.put(pairKey(d), d);
        }
        List<TrendCardDto.Point> out = new ArrayList<>();
        for (MetricViewDto s : sys) {
            MetricViewDto d = diaByKey.get(pairKey(s));
            if (d != null) {
                out.add(new TrendCardDto.Point(s.recordedAt(), s.value(), d.value(), s.groupId() != null ? s.groupId() : s.id()));
            }
        }
        return out;
    }

    private static String pairKey(MetricViewDto r) {
        return StringUtils.hasText(r.groupId()) ? "g:" + r.groupId() : "t:" + r.recordedAt();
    }

    private static String mealOf(MetricViewDto r) {
        if (r.extra() == null) {
            return null;
        }
        Object v = r.extra().get("mealContext");
        return v == null ? null : String.valueOf(v);
    }

    /** 窗内序列，升序，最多 30 点。 */
    private List<MetricViewDto> series(
            String tenantId, String peopleId, MetricTypeEnum type, LocalDateTime from, LocalDateTime to) {
        List<MetricViewDto> rows =
                new ArrayList<>(metricService.listForPatient(tenantId, peopleId, type.name(), from, to, MAX_POINTS));
        rows.removeIf(r -> r.value() == null || r.recordedAt() == null);
        Collections.reverse(rows);
        return rows;
    }

    private MetricViewDto latestOverall(String tenantId, String peopleId, MetricTypeEnum type) {
        List<MetricViewDto> rows = metricService.listForPatient(tenantId, peopleId, type.name(), null, null, 1);
        return rows == null || rows.isEmpty() ? null : rows.get(0);
    }

    private static TrendCardDto emptyCard(String metric, String title, String unit, String linkPath) {
        TrendCardDto c = new TrendCardDto();
        c.setMetric(metric);
        c.setTitle(title);
        c.setUnit(unit);
        c.setLinkPath(linkPath);
        c.setStatus(AssistantConstants.STATUS_EMPTY);
        c.setDirection(AssistantConstants.DIR_UNKNOWN);
        return c;
    }

    /** 无租户直接 EMPTY；单卡异常只让这张卡 ERROR，其余照常。 */
    private TrendCardDto guarded(TrendCardDto card, String tenantId, java.util.function.Consumer<TrendCardDto> fill) {
        if (!StringUtils.hasText(tenantId)) {
            return card;
        }
        try {
            fill.accept(card);
        } catch (Exception e) {
            log.warn("assistant trend card failed metric={} err={}", card.getMetric(), e.getMessage());
            TrendCardDto failed = emptyCard(card.getMetric(), card.getTitle(), card.getUnit(), card.getLinkPath());
            failed.setStatus(AssistantConstants.STATUS_ERROR);
            return failed;
        }
        return card;
    }
}
