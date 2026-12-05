package com.healix.agent.observation;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * v0.2.2 §1。只判断删除阈值，不执行 SQL，也不删除分区。
 *
 * <p>月份 M 的分区是半开区间 [M 月 1 日 00:00, 下月 1 日 00:00)。
 * 删除条件：now &gt;= 下月 1 日 00:00 + N 个 24 小时。
 */
public final class RetentionPolicy {

    private RetentionPolicy() {}

    public static Instant threshold(YearMonth month, int retainedDays, ZoneId zone) {
        ZonedDateTime nextMonthStart = month.plusMonths(1).atDay(1).atStartOfDay(zone);
        return nextMonthStart.toInstant().plus(Duration.ofHours(retainedDays * 24L));
    }

    public static boolean mayDrop(Instant now, YearMonth month, int retainedDays, ZoneId zone) {
        return !now.isBefore(threshold(month, retainedDays, zone));
    }

    public static Duration elapsedAtThreshold(Instant rowTime, YearMonth month, int retainedDays, ZoneId zone) {
        return Duration.between(rowTime, threshold(month, retainedDays, zone));
    }
}
