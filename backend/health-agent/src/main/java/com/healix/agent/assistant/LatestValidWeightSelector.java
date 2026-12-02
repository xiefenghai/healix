package com.healix.agent.assistant;

import com.healix.core.vitals.enums.MetricTypeEnum;
import com.healix.core.vitals.support.VitalValueRules;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.util.StringUtils;

/**
 * B2 体重数据获取层：在已按 AD-3 排序的候选上，按 AD-1 / AD-5 选出最新有效体重。
 *
 * <p>不查库；有效性判断在 Calculator 调用前完成。数值范围复用 {@link VitalValueRules}，不另写阈值。
 */
public final class LatestValidWeightSelector {

    /** 与 AssistantConstants.STALE_AFTER_DAYS 同数，语义为进度候选窗。 */
    public static final int WINDOW_DAYS = 14;

    /** v1.2：记录时间晚于当前超过 5 分钟视为异常，跳过。 */
    public static final int FUTURE_TOLERANCE_MINUTES = 5;

    private LatestValidWeightSelector() {}

    /** 已通过单位规范化与 VitalValueRules 的有效读数（kg）。 */
    public record WeightReading(BigDecimal valueKg, LocalDateTime recordedAt, String sourceId) {}

    /**
     * 候选须已按 {@code recorded_at DESC, pk_id DESC} 排序；查询侧应已限定 14 天窗。
     * 本方法仍防御性跳过窗外记录。
     *
     * @param asOf 进度「当前」时刻（Asia/Shanghai）
     */
    public static Optional<WeightReading> selectLatestValid(
            List<? extends WeightCandidate> candidates, LocalDateTime asOf) {
        if (candidates == null || candidates.isEmpty() || asOf == null) {
            return Optional.empty();
        }
        LocalDateTime windowStart = asOf.minusDays(WINDOW_DAYS);
        LocalDateTime futureLimit = asOf.plusMinutes(FUTURE_TOLERANCE_MINUTES);
        for (WeightCandidate c : candidates) {
            if (c == null) {
                continue;
            }
            if (c.recordedAt() == null) {
                continue;
            }
            // 14 天闭区间下界：recorded_at >= asOf-14d；上界异常：> asOf+5min
            if (c.recordedAt().isBefore(windowStart) || c.recordedAt().isAfter(futureLimit)) {
                continue;
            }
            if (c.value() == null) {
                continue;
            }
            Optional<String> unit = normalizeWeightUnit(c.unit());
            if (unit.isEmpty()) {
                continue;
            }
            // 复用写入侧同一套生理范围，禁止自写 20～300
            if (!VitalValueRules.isPlausible(MetricTypeEnum.WEIGHT.name(), c.value())) {
                continue;
            }
            return Optional.of(new WeightReading(c.value(), c.recordedAt(), c.sourceId()));
        }
        return Optional.empty();
    }

    /**
     * AD-5：kg 接受；公斤 → kg；斤 / null / 空 / 未知 → empty（missing）。
     * 禁止将空单位默认当成 kg。
     */
    public static Optional<String> normalizeWeightUnit(String raw) {
        if (!StringUtils.hasText(raw)) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        if ("kg".equalsIgnoreCase(trimmed) || "公斤".equals(trimmed)) {
            return Optional.of("kg");
        }
        // 斤及未知单位：不自动换算
        return Optional.empty();
    }

    /** 候选抽象，便于单测与 MetricViewDto 适配。 */
    public interface WeightCandidate {
        BigDecimal value();

        String unit();

        LocalDateTime recordedAt();

        String sourceId();
    }

    public record SimpleCandidate(
            BigDecimal value, String unit, LocalDateTime recordedAt, String sourceId) implements WeightCandidate {}
}
