package com.healix.obs.query;

import com.healix.common.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ObsQueryLimitsTest {

    @Test
    void rejectsMissingAndInvertedRange() {
        LocalDateTime t = LocalDateTime.of(2026, 12, 1, 0, 0);
        assertThrows(BusinessException.class, () -> ObsQueryLimits.requireRange(null, t, ObsQueryLimits.MAX_TRACE_RANGE));
        assertThrows(BusinessException.class, () -> ObsQueryLimits.requireRange(t, t, ObsQueryLimits.MAX_TRACE_RANGE));
    }

    @Test
    void rejectsTooWideTraceRange() {
        LocalDateTime from = LocalDateTime.of(2026, 12, 1, 0, 0);
        LocalDateTime to = from.plusDays(8);
        assertThrows(
                BusinessException.class,
                () -> ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_TRACE_RANGE));
    }

    @Test
    void clampsPageSize() {
        assertEquals(20, ObsQueryLimits.clampPageSize(0));
        assertEquals(100, ObsQueryLimits.clampPageSize(500));
        assertEquals(1, ObsQueryLimits.clampPage(0));
    }

    @Test
    void approxP95UsesHistogramUpperBound() {
        long[] hist = {0, 0, 95, 5, 0, 0, 0, 0};
        assertEquals(1000L, ObsOpsQueryService.approxP95(hist, 100));
        assertEquals(null, ObsOpsQueryService.approxP95(hist, 0));
    }
}
