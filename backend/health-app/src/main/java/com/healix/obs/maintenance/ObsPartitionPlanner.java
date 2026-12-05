package com.healix.obs.maintenance;

import com.healix.agent.observation.ObservationLimits;
import com.healix.agent.observation.RetentionPolicy;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 纯函数：未来分区补齐与到期分区候选。不执行 SQL。
 *
 * <p>提前 3 个自然月：覆盖 {@code [当前月, 当前月+3]} 共 4 个分区（与 schema 初始 202612–202703 口径一致）。
 */
public final class ObsPartitionPlanner {

    /** 当前月起向前覆盖的月数（含当前月）= 1 + 3。 */
    public static final int ENSURE_MONTH_SPAN = 4;

    private ObsPartitionPlanner() {}

    public static YearMonth currentMonth(Clock clock) {
        Objects.requireNonNull(clock, "clock");
        return YearMonth.from(clock.instant().atZone(clock.getZone()));
    }

    /** 需要确保存在的月份：当前月 … 当前月+3。 */
    public static List<YearMonth> monthsToEnsure(Clock clock) {
        YearMonth start = currentMonth(clock);
        List<YearMonth> out = new ArrayList<>(ENSURE_MONTH_SPAN);
        for (int i = 0; i < ENSURE_MONTH_SPAN; i++) {
            out.add(start.plusMonths(i));
        }
        return List.copyOf(out);
    }

    /**
     * 相对已有分区，按时间升序返回仍需 {@code ADD PARTITION} 的月份。
     * 已存在的跳过；不创建早于「需要集合」之外的历史月。
     */
    public static List<YearMonth> missingMonthsToAdd(Clock clock, Set<YearMonth> existing) {
        Set<YearMonth> have = existing == null ? Set.of() : existing;
        List<YearMonth> missing = new ArrayList<>();
        for (YearMonth m : monthsToEnsure(clock)) {
            if (!have.contains(m)) {
                missing.add(m);
            }
        }
        missing.sort(Comparator.naturalOrder());
        return List.copyOf(missing);
    }

    /** 从分区名集合解析已有月份；非法名忽略（不进入 SQL）。 */
    public static Set<YearMonth> parseExistingMonths(Iterable<String> partitionNames) {
        LinkedHashSet<YearMonth> out = new LinkedHashSet<>();
        if (partitionNames == null) {
            return Set.of();
        }
        for (String name : partitionNames) {
            if (ObsPartitionNames.isValidPartitionName(name)) {
                out.add(ObsPartitionNames.parsePartitionName(name));
            }
        }
        return Set.copyOf(out);
    }

    public static List<YearMonth> droppableMonths(
            Instant now, ZoneId zone, Set<YearMonth> existing, ObsPartitionTable.RetentionKind kind) {
        int days = kind == ObsPartitionTable.RetentionKind.HOURLY
                ? ObservationLimits.HOURLY_RETENTION_DAYS
                : ObservationLimits.RAW_RETENTION_DAYS;
        List<YearMonth> droppable = existing.stream()
                .filter(m -> RetentionPolicy.mayDrop(now, m, days, zone))
                .sorted()
                .collect(Collectors.toList());
        return List.copyOf(droppable);
    }

    public static int retentionDays(ObsPartitionTable.RetentionKind kind) {
        return kind == ObsPartitionTable.RetentionKind.HOURLY
                ? ObservationLimits.HOURLY_RETENTION_DAYS
                : ObservationLimits.RAW_RETENTION_DAYS;
    }
}
