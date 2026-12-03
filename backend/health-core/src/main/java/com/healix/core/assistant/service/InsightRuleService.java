package com.healix.core.assistant.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.healix.common.domain.EntityMeta;
import com.healix.common.util.JsonUtils;
import com.healix.core.assistant.domain.AiDailyAdvice;
import com.healix.core.assistant.domain.AiInsight;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.dto.TrendCardDto;
import com.healix.core.assistant.enums.InsightStatusEnum;
import com.healix.core.assistant.mapper.AiDailyAdviceMapper;
import com.healix.core.assistant.mapper.AiInsightMapper;
import com.healix.core.assistant.support.AssistantConstants;
import com.healix.core.assistant.support.AssistantNumbers;
import com.healix.core.assistant.support.MetricReferenceRanges;
import com.healix.core.careplan.dto.CarePlanTodayDto;
import com.healix.core.careplan.service.CarePlanCheckinService;
import com.healix.core.observation.dto.MetricViewDto;
import com.healix.core.observation.service.MetricService;
import com.healix.core.vitals.enums.MetricTypeEnum;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 轻量洞察规则（一期）：打开首页时对「当前这一个就诊人」同步跑规则，落洞察并投影成 ≤3 条今日建议。
 *
 * <p>全部是描述性规则：只报数据点数、首尾差、是否高于/低于参考范围，不输出诊断或「危险」结论；
 * 不设 P0（危急值表未确认前不自定临床阈值）；不调模型、不起 Job、不写 notify。
 * 计算入口与日后平台 Job 共用 {@link #ensureTodayAdvices}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InsightRuleService {

    private static final DateTimeFormatter MD = DateTimeFormatter.ofPattern("M月d日");
    private static final String LOCK_PREFIX = "assistant:insight:";

    private final TrendSummaryService trendSummaryService;
    private final MetricService metricService;
    private final CarePlanCheckinService checkinService;
    private final AssistantAccessGuard accessGuard;
    private final AiInsightMapper insightMapper;
    private final AiDailyAdviceMapper adviceMapper;
    private final ObjectProvider<StringRedisTemplate> redisProvider;

    /** 一条规则命中的候选，持久化前的中间形态。 */
    private record Candidate(
            String ruleCode,
            String subjectKey,
            String category,
            String priority,
            String title,
            String text,
            String sourceLabel,
            String directionBucket,
            LocalDate windowStart,
            LocalDateTime validUntil,
            List<EvidenceFact> evidence) {

        String fingerprint(String peopleId) {
            return AssistantNumbers.sha256Hex(
                    peopleId + "|" + ruleCode + "|" + subjectKey + "|" + windowStart + "|" + directionBucket);
        }
    }

    /**
     * 确保「今天」的建议行存在并返回有效的（ACTIVE / READ）几条。
     *
     * <p>当天已有建议行且不要求刷新时不重算；{@code refresh=true}（记录页返回助手时）重算并替换尚未已读的建议。
     * 同一就诊人同一天并发打开首页时用 Redis 短锁串行，抢不到锁则只读已有行；
     * 数据库唯一键 (people_id, biz_date, fingerprint) 兜底，不会写出重复行。
     */
    public List<AiDailyAdvice> ensureTodayAdvices(String accountId, String peopleId, boolean refresh) {
        accessGuard.assertOwned(accountId, peopleId);
        LocalDate today = LocalDate.now(AssistantConstants.ZONE);
        List<AiDailyAdvice> existing = adviceMapper.listByDate(peopleId, today);
        if (!existing.isEmpty() && !refresh) {
            return activeOf(existing);
        }
        String lockKey = LOCK_PREFIX + peopleId + ":" + today;
        Boolean locked = tryLock(lockKey);
        if (Boolean.FALSE.equals(locked)) {
            return activeOf(existing);
        }
        try {
            String tenantId = accessGuard.resolveTenantId(peopleId);
            boolean inCare = accessGuard.isInCare(peopleId);
            return generate(peopleId, tenantId, inCare, today);
        } catch (RuntimeException e) {
            // 规则计算失败不拖垮首页：返回已有行，下次打开再试
            log.warn("assistant insight generate failed peopleTail={} err={}", tail(peopleId), e.getMessage());
            return activeOf(adviceMapper.listByDate(peopleId, today));
        } finally {
            if (Boolean.TRUE.equals(locked)) {
                unlock(lockKey);
            }
        }
    }

    /**
     * 窗内点数已足够（&gt;1）时，立即作废仍 ACTIVE/NEW 的同指标 {@code METRIC_SPARSE}。
     *
     * <p>首页 {@link #generate} 对账本可 expire，但 Agent 读洞察只走 listFeed+时间到期，补记体重后
     * 旧「近7天没有新记录」会在 validUntil 内继续污染 Tool/Context。本方法供读路径在列表前调用。
     */
    public void expireSupersededSparse(String accountId, String peopleId) {
        accessGuard.assertOwned(accountId, peopleId);
        String tenantId = accessGuard.resolveTenantId(peopleId);
        if (!StringUtils.hasText(tenantId)) {
            return;
        }
        List<TrendCardDto> cards;
        try {
            cards = trendSummaryService.summarize(tenantId, peopleId, AssistantConstants.TREND_WINDOW_DAYS);
        } catch (RuntimeException e) {
            log.warn("expireSupersededSparse trends failed peopleTail={} err={}", tail(peopleId), e.getMessage());
            return;
        }
        Set<String> sufficient = new HashSet<>();
        for (TrendCardDto c : cards) {
            if (c != null
                    && !AssistantConstants.STATUS_ERROR.equals(c.getStatus())
                    && c.getPointCount() > 1
                    && StringUtils.hasText(c.getMetric())) {
                sufficient.add(c.getMetric());
            }
        }
        if (sufficient.isEmpty()) {
            return;
        }
        for (AiInsight old : insightMapper.listByStatuses(
                peopleId, List.of(InsightStatusEnum.NEW.name(), InsightStatusEnum.ACTIVE.name()))) {
            if (old == null || !AssistantConstants.RULE_METRIC_SPARSE.equals(old.getRuleCode())) {
                continue;
            }
            String metric = sparseSubjectMetric(old.getEvidenceJson());
            if (metric != null && sufficient.contains(metric)) {
                insightMapper.updateStatus(old.getId(), InsightStatusEnum.EXPIRED.name(), null, null);
            }
        }
    }

    /**
     * 从 sparse 证据还原指标编码。写入时 factId = metric.toLowerCase() + ".count"（如 weight.count → WEIGHT）。
     * fingerprint 已是 sha256，不可反解 subjectKey。
     */
    static String sparseSubjectMetric(String evidenceJson) {
        if (!StringUtils.hasText(evidenceJson)) {
            return null;
        }
        try {
            List<EvidenceFact> facts = JsonUtils.fromJson(evidenceJson, new TypeReference<List<EvidenceFact>>() {});
            if (facts == null) {
                return null;
            }
            for (EvidenceFact f : facts) {
                if (f == null || !StringUtils.hasText(f.factId()) || !f.factId().endsWith(".count")) {
                    continue;
                }
                String prefix = f.factId().substring(0, f.factId().length() - ".count".length());
                if (StringUtils.hasText(prefix)) {
                    return prefix.toUpperCase(Locale.ROOT);
                }
            }
        } catch (RuntimeException ignored) {
            return null;
        }
        return null;
    }

    // ------------------------------------------------------------------ 生成

    private List<AiDailyAdvice> generate(String peopleId, String tenantId, boolean inCare, LocalDate today) {
        LocalDateTime now = LocalDateTime.now(AssistantConstants.ZONE);
        insightMapper.expireDue(peopleId, now);

        EvalResult eval = evaluate(peopleId, tenantId, inCare, today, now);
        Map<String, AiInsight> insightByFp = new LinkedHashMap<>();
        for (Candidate c : eval.candidates()) {
            AiInsight row = upsertInsight(c, peopleId, tenantId, now);
            insightByFp.put(c.fingerprint(peopleId), row);
        }
        // 条件不再成立（如新测量回到参考范围）的旧洞察立即过期；规则没算完整时不动它们
        if (eval.complete()) {
            for (AiInsight old : insightMapper.listByStatuses(
                    peopleId, List.of(InsightStatusEnum.NEW.name(), InsightStatusEnum.ACTIVE.name()))) {
                boolean stillHolds = eval.candidates().stream()
                        .anyMatch(c -> insightByFp.containsKey(c.fingerprint(peopleId))
                                && insightByFp.get(c.fingerprint(peopleId)).getId().equals(old.getId()));
                if (!stillHolds) {
                    insightMapper.updateStatus(old.getId(), InsightStatusEnum.EXPIRED.name(), null, null);
                }
            }
        }
        syncAdvices(peopleId, tenantId, today, eval.candidates(), insightByFp);
        return activeOf(adviceMapper.listByDate(peopleId, today));
    }

    private record EvalResult(List<Candidate> candidates, boolean complete) {}

    private EvalResult evaluate(String peopleId, String tenantId, boolean inCare, LocalDate today, LocalDateTime now) {
        List<Candidate> out = new ArrayList<>();
        if (!StringUtils.hasText(tenantId)) {
            // 没有家庭租户读不到指标：不生成个人建议，首页只显示「去记录」空状态
            return new EvalResult(out, true);
        }
        boolean complete = true;
        LocalDate windowStart = today.minusDays(AssistantConstants.TREND_WINDOW_DAYS - 1L);
        LocalDateTime endOfDay = today.plusDays(1).atStartOfDay().minusSeconds(1);

        Map<String, TrendCardDto> cards = new HashMap<>();
        try {
            for (TrendCardDto c : trendSummaryService.summarize(
                    tenantId, peopleId, AssistantConstants.TREND_WINDOW_DAYS)) {
                cards.put(c.getMetric(), c);
                if (AssistantConstants.STATUS_ERROR.equals(c.getStatus())) {
                    complete = false;
                }
            }
        } catch (RuntimeException e) {
            log.warn("assistant insight trends failed peopleTail={} err={}", tail(peopleId), e.getMessage());
            return new EvalResult(out, false);
        }

        TrendCardDto weight = cards.get(AssistantConstants.METRIC_WEIGHT);
        TrendCardDto bp = cards.get(AssistantConstants.METRIC_BLOOD_PRESSURE);
        TrendCardDto glucose = cards.get(AssistantConstants.METRIC_BLOOD_GLUCOSE);
        TrendCardDto bmi = cards.get(AssistantConstants.METRIC_BMI);
        TrendCardDto sleep = cards.get(AssistantConstants.METRIC_SLEEP);
        TrendCardDto exercise = cards.get(AssistantConstants.METRIC_EXERCISE);
        String closing = inCare ? "需要时请联系健管师或医生。" : "需要时请咨询医生。";

        // ---- METRIC_VS_REF（P1，陈旧降到 P4） ----
        addBpVsRef(out, bp, windowStart, closing, now);
        addGlucoseVsRef(out, glucose, windowStart, closing, now);
        addBmiVsRef(out, bmi, windowStart, closing, now);
        try {
            addHeartRateVsRef(out, tenantId, peopleId, windowStart, closing, now);
        } catch (RuntimeException e) {
            complete = false;
            log.warn("assistant insight hr failed peopleTail={} err={}", tail(peopleId), e.getMessage());
        }

        // ---- METRIC_DELTA（P2，≥3 点，仅体重与血压） ----
        addDelta(out, weight, "体重", "kg", false, windowStart, now);
        addDelta(out, bp, "血压", "mmHg", true, windowStart, now);

        // ---- 方案任务（仅在管） ----
        if (inCare) {
            try {
                addPlanRules(out, tenantId, peopleId, today, endOfDay);
            } catch (RuntimeException e) {
                complete = false;
                log.warn("assistant insight plan failed peopleTail={} err={}", tail(peopleId), e.getMessage());
            }
        }

        // ---- 睡眠 / 运动描述 ----
        addSleep(out, sleep, windowStart, now);
        addExercise(out, exercise, windowStart, now);

        // ---- METRIC_SPARSE（P5，引导去记录）；血糖只对记录过的人提示，避免对不测血糖的人反复催 ----
        addSparse(out, weight, "体重", true, windowStart, now);
        addSparse(out, bp, "血压", true, windowStart, now);
        addSparse(out, glucose, "血糖", false, windowStart, now);
        return new EvalResult(out, complete);
    }

    // ------------------------------------------------------------------ 规则

    private void addBpVsRef(
            List<Candidate> out, TrendCardDto bp, LocalDate windowStart, String closing, LocalDateTime now) {
        if (bp == null || !isHighOrLow(bp.getRefFlag()) || bp.getSystolic() == null) {
            return;
        }
        boolean high = AssistantConstants.REF_HIGH.equals(bp.getRefFlag());
        String value = AssistantNumbers.plain(bp.getSystolic())
                + (bp.getDiastolic() == null ? "" : "/" + AssistantNumbers.plain(bp.getDiastolic()));
        String text = stalePrefix(bp.isStale())
                + "最近一次血压 " + value + " mmHg（" + MD.format(bp.getLatestAt()) + "），"
                + (high ? "高于" : "低于") + "参考范围（" + MetricReferenceRanges.bloodPressureRefText() + "）。"
                + (high ? "建议按医生意见处理。" : "") + closing;
        List<EvidenceFact> facts = new ArrayList<>();
        facts.add(fact("bp.sys", "收缩压", AssistantNumbers.plain(bp.getSystolic()), "mmHg", bp.getLatestAt(), "vital_record", bp.getLatestSourceId()));
        if (bp.getDiastolic() != null) {
            facts.add(fact("bp.dia", "舒张压", AssistantNumbers.plain(bp.getDiastolic()), "mmHg", bp.getLatestAt(), "vital_record", bp.getLatestSourceId()));
        }
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_VS_REF,
                AssistantConstants.METRIC_BLOOD_PRESSURE,
                "METRIC",
                bp.isStale() ? "P4" : "P1",
                high ? "血压高于参考范围" : "血压低于参考范围",
                text,
                "最近一次血压",
                high ? "HIGH" : "LOW",
                windowStart,
                now.plusHours(48),
                facts));
    }

    private void addGlucoseVsRef(
            List<Candidate> out, TrendCardDto glucose, LocalDate windowStart, String closing, LocalDateTime now) {
        if (glucose == null || !isHighOrLow(glucose.getRefFlag()) || glucose.getLatest() == null) {
            return;
        }
        boolean high = AssistantConstants.REF_HIGH.equals(glucose.getRefFlag());
        String meal = MetricReferenceRanges.mealLabel(glucose.getMealContext());
        String text = stalePrefix(glucose.isStale())
                + "最近一次" + meal + "血糖 " + AssistantNumbers.plain(glucose.getLatest()) + " mmol/L（"
                + MD.format(glucose.getLatestAt()) + "），" + (high ? "高于" : "低于") + "参考范围（"
                + MetricReferenceRanges.glucoseRefText(glucose.getMealContext()) + "）。"
                + (high ? "建议按医生意见处理。" : "") + closing;
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_VS_REF,
                AssistantConstants.METRIC_BLOOD_GLUCOSE + ":" + MetricReferenceRanges.normalizeMeal(glucose.getMealContext()),
                "METRIC",
                glucose.isStale() ? "P4" : "P1",
                high ? "血糖高于参考范围" : "血糖低于参考范围",
                text,
                "最近一次血糖",
                high ? "HIGH" : "LOW",
                windowStart,
                now.plusHours(48),
                List.of(fact("glucose.latest", meal + "血糖", AssistantNumbers.plain(glucose.getLatest()), "mmol/L",
                        glucose.getLatestAt(), "vital_record", glucose.getLatestSourceId()))));
    }

    private void addBmiVsRef(
            List<Candidate> out, TrendCardDto bmi, LocalDate windowStart, String closing, LocalDateTime now) {
        if (bmi == null || !isHighOrLow(bmi.getRefFlag()) || bmi.getLatest() == null) {
            return;
        }
        boolean high = AssistantConstants.REF_HIGH.equals(bmi.getRefFlag());
        String text = stalePrefix(bmi.isStale())
                + "按最近的身高体重算，BMI 为 " + AssistantNumbers.plain(bmi.getLatest()) + "，"
                + (high ? "高于" : "低于") + "参考范围（" + AssistantNumbers.plain(MetricReferenceRanges.BMI_LOW) + "~"
                + AssistantNumbers.plain(MetricReferenceRanges.BMI_HIGH) + "）。这只是按记录计算的数值，" + closing;
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_VS_REF,
                AssistantConstants.METRIC_BMI,
                "METRIC",
                bmi.isStale() ? "P4" : "P1",
                high ? "BMI 高于参考范围" : "BMI 低于参考范围",
                text,
                "最近的身高体重",
                high ? "HIGH" : "LOW",
                windowStart,
                now.plusHours(48),
                List.of(
                        fact("bmi.latest", "BMI", AssistantNumbers.plain(bmi.getLatest()), null, bmi.getLatestAt(), "vital_record", null),
                        fact("bmi.weight", "体重", AssistantNumbers.plain(bmi.getWeightKg()), "kg", bmi.getWeightAt(), "vital_record", null),
                        fact("bmi.height", "身高", AssistantNumbers.plain(bmi.getHeightCm()), "cm", bmi.getHeightAt(), "vital_record", null))));
    }

    private void addHeartRateVsRef(
            List<Candidate> out,
            String tenantId,
            String peopleId,
            LocalDate windowStart,
            String closing,
            LocalDateTime now) {
        List<MetricViewDto> rows =
                metricService.listForPatient(tenantId, peopleId, MetricTypeEnum.HEART_RATE.name(), null, null, 1);
        if (rows == null || rows.isEmpty() || rows.get(0).value() == null) {
            return;
        }
        MetricViewDto r = rows.get(0);
        String flag = MetricReferenceRanges.flagHeartRate(r.value());
        if (!isHighOrLow(flag)) {
            return;
        }
        boolean stale = r.recordedAt().isBefore(now.minusDays(AssistantConstants.STALE_AFTER_DAYS));
        boolean high = AssistantConstants.REF_HIGH.equals(flag);
        String text = stalePrefix(stale)
                + "最近一次心率 " + AssistantNumbers.plain(r.value()) + " 次/分（" + MD.format(r.recordedAt()) + "），"
                + (high ? "高于" : "低于") + "参考范围（" + MetricReferenceRanges.heartRateRefText() + "）。" + closing;
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_VS_REF,
                "HEART_RATE",
                "METRIC",
                stale ? "P4" : "P1",
                high ? "心率高于参考范围" : "心率低于参考范围",
                text,
                "最近一次心率",
                high ? "HIGH" : "LOW",
                windowStart,
                now.plusHours(48),
                List.of(fact("hr.latest", "心率", AssistantNumbers.plain(r.value()), "次/分", r.recordedAt(), "vital_record", r.id()))));
    }

    private void addDelta(
            List<Candidate> out,
            TrendCardDto card,
            String name,
            String unit,
            boolean pair,
            LocalDate windowStart,
            LocalDateTime now) {
        if (card == null
                || !AssistantConstants.STATUS_OK.equals(card.getStatus())
                || card.isStale()
                || card.getPointCount() < 3
                || !card.isSufficient()
                || card.getPoints().isEmpty()) {
            return;
        }
        TrendCardDto.Point first = card.getPoints().get(0);
        TrendCardDto.Point last = card.getPoints().get(card.getPoints().size() - 1);
        String from = pair && first.value2() != null
                ? AssistantNumbers.plain(first.value()) + "/" + AssistantNumbers.plain(first.value2())
                : AssistantNumbers.plain(first.value());
        String to = pair && last.value2() != null
                ? AssistantNumbers.plain(last.value()) + "/" + AssistantNumbers.plain(last.value2())
                : AssistantNumbers.plain(last.value());
        String dir = card.getDirection();
        String tail;
        if (AssistantConstants.DIR_UP.equals(dir)) {
            tail = (pair ? "收缩压" : "") + "上升 " + AssistantNumbers.plainAbs(card.getDelta()) + " " + unit;
        } else if (AssistantConstants.DIR_DOWN.equals(dir)) {
            tail = (pair ? "收缩压" : "") + "下降 " + AssistantNumbers.plainAbs(card.getDelta()) + " " + unit;
        } else {
            tail = "基本持平";
        }
        String text = "近 7 天" + name + "从 " + from + " 变为 " + to + " " + unit + "，" + tail + "（共 "
                + card.getPointCount() + " 次记录）。这只是记录上的变化，不能据此判断健康结论。";
        List<EvidenceFact> facts = new ArrayList<>();
        String key = pair ? "bp" : "weight";
        facts.add(fact(key + ".first", name + "首次", from, unit, first.at(), "vital_record", first.sourceId()));
        facts.add(fact(key + ".last", name + "最近", to, unit, last.at(), "vital_record", last.sourceId()));
        facts.add(fact(key + ".delta", name + "变化", AssistantNumbers.plain(card.getDelta()), unit, last.at(), "vital_record", null));
        facts.add(fact(key + ".count", name + "记录次数", String.valueOf(card.getPointCount()), "次", last.at(), "vital_record", null));
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_DELTA,
                card.getMetric(),
                "METRIC",
                "P2",
                "近 7 天" + name + "变化",
                text,
                "近 7 天" + name,
                dir,
                windowStart,
                now.plusHours(48),
                facts));
    }

    private void addPlanRules(
            List<Candidate> out, String tenantId, String peopleId, LocalDate today, LocalDateTime endOfDay) {
        CarePlanTodayDto plan = checkinService.getPatientToday(tenantId, peopleId, today);
        // planId 为空说明没有生效中的已发布方案：不生成方案类建议
        if (plan == null || !StringUtils.hasText(plan.getPlanId()) || plan.getTotalTasks() <= 0) {
            return;
        }
        LocalDateTime at = today.atStartOfDay();
        List<EvidenceFact> facts = List.of(
                fact("plan.total", "今日任务总数", String.valueOf(plan.getTotalTasks()), "项", at, "care_plan_task", plan.getPlanId()),
                fact("plan.done", "今日已完成", String.valueOf(plan.getDoneTasks()), "项", at, "care_plan_task_checkin", plan.getPlanId()),
                fact("plan.pending", "今日待完成", String.valueOf(plan.getPendingTasks()), "项", at, "care_plan_task", plan.getPlanId()));
        if (plan.getPendingTasks() > 0) {
            out.add(new Candidate(
                    AssistantConstants.RULE_PLAN_PENDING,
                    "TASK:" + today,
                    "TASK",
                    "P2",
                    "今日还有任务待完成",
                    "今天还有 " + plan.getPendingTasks() + " 项任务待完成（共 " + plan.getTotalTasks() + " 项，已完成 "
                            + plan.getDoneTasks() + " 项）。",
                    "今日方案任务",
                    "NONE",
                    today,
                    endOfDay,
                    facts));
        } else if (plan.getDoneTasks() > 0) {
            out.add(new Candidate(
                    AssistantConstants.RULE_PLAN_PROGRESS,
                    "TASK:" + today,
                    "PLAN",
                    "P3",
                    "今日任务都处理完了",
                    "今天的 " + plan.getTotalTasks() + " 项任务都处理完了，其中已完成 " + plan.getDoneTasks() + " 项。",
                    "今日方案任务",
                    "NONE",
                    today,
                    endOfDay,
                    facts));
        }
    }

    private void addSleep(List<Candidate> out, TrendCardDto sleep, LocalDate windowStart, LocalDateTime now) {
        if (sleep == null
                || !AssistantConstants.STATUS_OK.equals(sleep.getStatus())
                || sleep.isStale()
                || sleep.getPointCount() < 3
                || sleep.getAvg() == null
                || sleep.getMin() == null) {
            return;
        }
        LocalDateTime at = sleep.getLatestAt();
        out.add(new Candidate(
                AssistantConstants.RULE_SLEEP_LOG,
                AssistantConstants.METRIC_SLEEP,
                "SLEEP",
                "P3",
                "近 7 天睡眠记录",
                "近 7 天有 " + sleep.getPointCount() + " 天记录了睡眠，平均每天 " + AssistantNumbers.plain(sleep.getAvg())
                        + " 分钟，最短一天 " + AssistantNumbers.plain(sleep.getMin()) + " 分钟。",
                "近 7 天睡眠",
                "NONE",
                windowStart,
                now.plusHours(48),
                List.of(
                        fact("sleep.count", "有睡眠记录的天数", String.valueOf(sleep.getPointCount()), "天", at, "sleep_log", null),
                        fact("sleep.avg", "平均睡眠时长", AssistantNumbers.plain(sleep.getAvg()), "分钟", at, "sleep_log", null),
                        fact("sleep.min", "最短一天", AssistantNumbers.plain(sleep.getMin()), "分钟", at, "sleep_log", null))));
    }

    private void addExercise(List<Candidate> out, TrendCardDto exercise, LocalDate windowStart, LocalDateTime now) {
        if (exercise == null
                || !AssistantConstants.STATUS_OK.equals(exercise.getStatus())
                || exercise.isStale()
                || exercise.getPointCount() < 1
                || exercise.getTotal() == null) {
            return;
        }
        LocalDateTime at = exercise.getLatestAt();
        out.add(new Candidate(
                AssistantConstants.RULE_EXERCISE_LOG,
                AssistantConstants.METRIC_EXERCISE,
                "EXERCISE",
                "P3",
                "近 7 天运动记录",
                "近 7 天有 " + exercise.getPointCount() + " 天记录了运动，合计 " + AssistantNumbers.plain(exercise.getTotal())
                        + " 分钟。",
                "近 7 天运动",
                "NONE",
                windowStart,
                now.plusHours(48),
                List.of(
                        fact("exercise.days", "有运动记录的天数", String.valueOf(exercise.getPointCount()), "天", at, "exercise_session", null),
                        fact("exercise.total", "运动合计", AssistantNumbers.plain(exercise.getTotal()), "分钟", at, "exercise_session", null))));
    }

    private void addSparse(
            List<Candidate> out,
            TrendCardDto card,
            String name,
            boolean always,
            LocalDate windowStart,
            LocalDateTime now) {
        if (card == null || AssistantConstants.STATUS_ERROR.equals(card.getStatus()) || card.getPointCount() > 1) {
            return;
        }
        boolean everRecorded = card.getLatest() != null;
        if (!always && !everRecorded) {
            return;
        }
        String text;
        if (card.getPointCount() == 1) {
            text = "近 7 天只有 1 次" + name + "记录，再记一次就能看到变化。";
        } else if (everRecorded) {
            text = "近 7 天没有新的" + name + "记录，上一次是 " + MD.format(card.getLatestAt()) + "，记一次就能继续看变化。";
        } else {
            text = "还没有" + name + "记录，记一次就能开始看变化。";
        }
        out.add(new Candidate(
                AssistantConstants.RULE_METRIC_SPARSE,
                card.getMetric(),
                "METRIC",
                "P5",
                "记录一下" + name,
                text,
                "近 7 天" + name,
                "NONE",
                windowStart,
                now.plusHours(24),
                List.of(fact(
                        card.getMetric().toLowerCase() + ".count",
                        name + "记录次数",
                        String.valueOf(card.getPointCount()),
                        "次",
                        card.getLatestAt() == null ? now : card.getLatestAt(),
                        "vital_record",
                        null))));
    }

    // ------------------------------------------------------------------ 持久化

    /** 洞察按指纹去重：同指纹有效期内只有一行；过期行让位给新周期。 */
    private AiInsight upsertInsight(Candidate c, String peopleId, String tenantId, LocalDateTime now) {
        String fp = c.fingerprint(peopleId);
        String evidenceJson = JsonUtils.toJson(c.evidence());
        AiInsight existing = insightMapper.findByFingerprint(peopleId, fp);
        if (existing != null) {
            boolean expired = InsightStatusEnum.EXPIRED.matches(existing.getStatus())
                    || (existing.getValidUntil() != null && !existing.getValidUntil().isAfter(now));
            if (!expired) {
                // 证据变了就刷新内容；已关闭的保持关闭，已读的不改正文
                boolean live = InsightStatusEnum.NEW.matches(existing.getStatus())
                        || InsightStatusEnum.ACTIVE.matches(existing.getStatus());
                if (live
                        && (!c.text().equals(existing.getTemplateText())
                                || !c.priority().equals(existing.getPriority()))) {
                    insightMapper.updateContent(
                            existing.getId(), c.priority(), c.title(), c.text(), c.text(), evidenceJson, c.validUntil());
                    return insightMapper.findById(existing.getId());
                }
                return existing;
            }
            // 唯一键 (people_id, fingerprint) 不含状态：把过期行的指纹改写成另一个哈希，给新周期腾位置
            insightMapper.rewriteFingerprint(
                    existing.getId(), AssistantNumbers.sha256Hex(existing.getFingerprint() + existing.getId()));
        }
        AiInsight row = new AiInsight();
        row.setPeopleId(peopleId);
        row.setTenantId(tenantId);
        row.setRuleCode(c.ruleCode());
        row.setFingerprint(fp);
        row.setPriority(c.priority());
        row.setStatus(InsightStatusEnum.NEW.name());
        row.setTitle(c.title());
        row.setTemplateText(c.text());
        row.setDisplayText(c.text());
        row.setNarrativeStatus("TEMPLATE");
        row.setEvidenceJson(evidenceJson);
        row.setValidUntil(c.validUntil());
        EntityMeta.onCreate(row);
        try {
            insightMapper.insert(row);
            return row;
        } catch (DuplicateKeyException e) {
            AiInsight other = insightMapper.findByFingerprint(peopleId, fp);
            if (other == null) {
                throw e;
            }
            return other;
        }
    }

    /**
     * 把候选投影成当天建议：最多 3 条；已读的保留正文，已关闭的当天不再出现，未读的被取代标 REPLACED。
     */
    private void syncAdvices(
            String peopleId,
            String tenantId,
            LocalDate today,
            List<Candidate> candidates,
            Map<String, AiInsight> insightByFp) {
        List<AiDailyAdvice> existing = adviceMapper.listByDate(peopleId, today);
        Map<String, AiDailyAdvice> byFp = new HashMap<>();
        for (AiDailyAdvice a : existing) {
            byFp.put(a.getAdviceFingerprint(), a);
        }
        int readCount = (int) existing.stream().filter(a -> "READ".equals(a.getStatus())).count();
        int slots = Math.max(0, AssistantConstants.MAX_DAILY_ADVICES - readCount);

        List<Candidate> ranked = new ArrayList<>(candidates);
        ranked.sort(Comparator.comparing(Candidate::priority));

        List<Candidate> picked = new ArrayList<>();
        for (Candidate c : ranked) {
            if (slots <= 0) {
                break;
            }
            AiInsight insight = insightByFp.get(c.fingerprint(peopleId));
            // 用户关闭过这条洞察：同指纹有效期内不再出现在建议里
            if (insight != null && InsightStatusEnum.DISMISSED.matches(insight.getStatus())) {
                continue;
            }
            AiDailyAdvice row = byFp.get(c.fingerprint(peopleId));
            if (row != null && ("DISMISSED".equals(row.getStatus()) || "READ".equals(row.getStatus()))) {
                continue;
            }
            picked.add(c);
            slots--;
        }

        Set<String> pickedFps = new HashSet<>();
        int sort = readCount + 1;
        for (Candidate c : picked) {
            String fp = c.fingerprint(peopleId);
            pickedFps.add(fp);
            AiInsight insight = insightByFp.get(fp);
            String insightId = insight == null ? null : insight.getId();
            AiDailyAdvice row = byFp.get(fp);
            if (row != null) {
                adviceMapper.updateContent(
                        row.getId(), c.priority(), c.category(), c.title(), c.text(), c.sourceLabel(), insightId, sort++, "ACTIVE");
                continue;
            }
            AiDailyAdvice n = new AiDailyAdvice();
            n.setPeopleId(peopleId);
            n.setTenantId(tenantId);
            n.setBizDate(today);
            n.setAdviceFingerprint(fp);
            n.setOrigin("PERSONAL");
            n.setCategory(c.category());
            n.setPriority(c.priority());
            n.setInsightId(insightId);
            n.setTitle(c.title());
            n.setBody(c.text());
            n.setPersonalized(1);
            n.setSourceLabel(c.sourceLabel());
            n.setStatus("ACTIVE");
            n.setSortNo(sort++);
            EntityMeta.onCreate(n);
            try {
                adviceMapper.insert(n);
            } catch (DuplicateKeyException e) {
                log.debug("assistant advice duplicate ignored fp={}", fp);
            }
        }
        // 未读且这次没入选的：被取代
        for (AiDailyAdvice a : existing) {
            if ("ACTIVE".equals(a.getStatus()) && !pickedFps.contains(a.getAdviceFingerprint())) {
                adviceMapper.updateStatus(a.getId(), "REPLACED");
            }
        }
    }

    // ------------------------------------------------------------------ 小工具

    private static List<AiDailyAdvice> activeOf(List<AiDailyAdvice> rows) {
        List<AiDailyAdvice> out = new ArrayList<>();
        for (AiDailyAdvice a : rows) {
            if ("ACTIVE".equals(a.getStatus()) || "READ".equals(a.getStatus())) {
                out.add(a);
            }
        }
        out.sort(Comparator.comparing(AiDailyAdvice::getSortNo));
        return out;
    }

    private static boolean isHighOrLow(String flag) {
        return AssistantConstants.REF_HIGH.equals(flag) || AssistantConstants.REF_LOW.equals(flag);
    }

    private static String stalePrefix(boolean stale) {
        return stale ? "这是较早的记录：" : "";
    }

    private static EvidenceFact fact(
            String factId, String label, String value, String unit, LocalDateTime at, String table, String sourceId) {
        return new EvidenceFact(factId, label, value, unit, at, table, sourceId);
    }

    private static String tail(String id) {
        return id == null || id.length() <= 6 ? id : id.substring(id.length() - 6);
    }

    /** @return TRUE 抢到锁；FALSE 被别人持有；null 表示 Redis 不可用，直接放行（唯一键兜底）。 */
    private Boolean tryLock(String key) {
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis == null) {
                return null;
            }
            return redis.opsForValue().setIfAbsent(key, "1", Duration.ofSeconds(20));
        } catch (Exception e) {
            log.debug("assistant insight lock skipped: {}", e.getMessage());
            return null;
        }
    }

    private void unlock(String key) {
        try {
            StringRedisTemplate redis = redisProvider.getIfAvailable();
            if (redis != null) {
                redis.delete(key);
            }
        } catch (Exception ignored) {
            // 锁自带 20 秒 TTL
        }
    }
}
