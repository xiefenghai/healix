package com.healix.obs.query;

import com.healix.common.exception.BusinessException;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Objects;

/** 观测查询护栏：强制时间窗与分页上限，禁止无时间条件全表扫。 */
public final class ObsQueryLimits {

    public static final int MAX_PAGE_SIZE = 100;
    public static final int DEFAULT_PAGE_SIZE = 20;
    /** 小时汇总总览 / Agent 分析最大跨度。 */
    public static final Duration MAX_HOURLY_RANGE = Duration.ofDays(31);
    /** Trace 头列表与明细类查询最大跨度。 */
    public static final Duration MAX_TRACE_RANGE = Duration.ofDays(7);

    private ObsQueryLimits() {}

    public static LocalDateTime requireFrom(LocalDateTime from) {
        if (from == null) {
            throw new BusinessException(400, "开始时间 from 必填");
        }
        return from;
    }

    public static LocalDateTime requireTo(LocalDateTime to) {
        if (to == null) {
            throw new BusinessException(400, "结束时间 to 必填");
        }
        return to;
    }

    public static void requireRange(LocalDateTime from, LocalDateTime to, Duration max) {
        requireFrom(from);
        requireTo(to);
        if (!to.isAfter(from)) {
            throw new BusinessException(400, "结束时间必须晚于开始时间");
        }
        Duration span = Duration.between(from, to);
        if (span.compareTo(Objects.requireNonNull(max)) > 0) {
            throw new BusinessException(400, "时间范围过大，最长 " + max.toDays() + " 天");
        }
    }

    public static int clampPage(int page) {
        return Math.max(1, page);
    }

    public static int clampPageSize(int pageSize) {
        if (pageSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }
}
