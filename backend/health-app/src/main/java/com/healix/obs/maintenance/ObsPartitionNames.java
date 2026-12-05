package com.healix.obs.maintenance;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 与 schema.sql 一致：分区名 {@code pYYYYMM}，边界为下月 1 日 00:00:00（半开区间右端）。
 * 不含 MAXVALUE。
 */
public final class ObsPartitionNames {

    private static final Pattern PARTITION_NAME = Pattern.compile("^p\\d{6}$");
    private static final DateTimeFormatter YM = DateTimeFormatter.ofPattern("yyyyMM", Locale.ROOT);

    private ObsPartitionNames() {}

    public static String partitionName(YearMonth month) {
        if (month == null) {
            throw new IllegalArgumentException("month required");
        }
        return "p" + month.format(YM);
    }

    /** VALUES LESS THAN 字面量，不含引号。 */
    public static String lessThanLiteral(YearMonth month) {
        LocalDateTime next = month.plusMonths(1).atDay(1).atStartOfDay();
        return next.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT));
    }

    public static YearMonth parsePartitionName(String partitionName) {
        if (!isValidPartitionName(partitionName)) {
            throw new IllegalArgumentException("invalid partition name: " + partitionName);
        }
        int year = Integer.parseInt(partitionName.substring(1, 5));
        int month = Integer.parseInt(partitionName.substring(5, 7));
        return YearMonth.of(year, month);
    }

    public static boolean isValidPartitionName(String partitionName) {
        return partitionName != null && PARTITION_NAME.matcher(partitionName).matches();
    }

    public static void requireValidPartitionName(String partitionName) {
        if (!isValidPartitionName(partitionName)) {
            throw new IllegalArgumentException("invalid partition name: " + partitionName);
        }
    }
}
