package com.healix.obs.tenantusage;

import com.healix.obs.tenantusage.JdbcTenantAiUsageRepository.HourlyAggregate;
import com.healix.obs.tenantusage.TenantAiUsageDtos.AgentBucket;
import com.healix.obs.tenantusage.TenantAiUsageDtos.HourlyPoint;
import com.healix.obs.tenantusage.TenantAiUsageDtos.SummaryResponse;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 统计口径：空数据、成功率、Token、多 Agent。 */
class TenantAiUsageStatsTest {

    @Test
    void emptyDenominatorShowsNullSuccessRate() {
        HourlyAggregate h = zeros();
        SummaryResponse r = TenantAiUsageService.toSummary(
                LocalDateTime.now().minusHours(1),
                LocalDateTime.now(),
                h,
                List.of(),
                List.of());
        assertTrue(r.empty());
        assertNull(r.successRate());
        assertNull(r.avgDurationMs());
        assertNull(r.approxP95Ms());
        assertNull(r.tokenPromptKnown());
    }

    @Test
    void successRateAndAvgDuration() {
        HourlyAggregate h = new HourlyAggregate(
                100, 80, 10, 5, 3, 2, 50_000, 1000, 2000, 3000, 0, histAt(300, 100));
        SummaryResponse r = TenantAiUsageService.toSummary(
                LocalDateTime.of(2026, 12, 1, 0, 0),
                LocalDateTime.of(2026, 12, 2, 0, 0),
                h,
                List.of(new AgentBucket("PATIENT", 60, 50, 5, 2, 2, 1, 50.0 / 60)),
                List.of(new HourlyPoint(LocalDateTime.of(2026, 12, 1, 10, 0), 40, 30, 5, 2, 2, 1)));
        assertEquals(0.8, r.successRate());
        assertEquals(500.0, r.avgDurationMs());
        assertEquals(1000L, r.tokenPromptKnown());
        assertFalse(r.tokenPartiallyMissing());
        assertEquals(1, r.byAgentType().size());
        assertEquals(1, r.hourlyTrend().size());
        assertEquals(300L, r.approxP95Ms());
    }

    @Test
    void tokenIncompleteFlaggedAndZeroSumIsUnknown() {
        HourlyAggregate h = new HourlyAggregate(10, 10, 0, 0, 0, 0, 1000, 0, 0, 0, 4, histAt(100, 10));
        SummaryResponse r = TenantAiUsageService.toSummary(
                LocalDateTime.now().minusHours(1), LocalDateTime.now(), h, List.of(), List.of());
        assertNull(r.tokenPromptKnown());
        assertTrue(r.tokenPartiallyMissing());
        assertEquals(4, r.tokenIncompleteCount());
    }

    @Test
    void approxP95NullWhenNoRequests() {
        assertNull(TenantAiUsageService.approxP95(new long[8], 0));
    }

    private static HourlyAggregate zeros() {
        return new HourlyAggregate(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, new long[8]);
    }

    private static long[] histAt(long boundMs, long count) {
        long[] hist = new long[8];
        long[] bounds = {100, 300, 1000, 3000, 10000, 30000, 60000, Long.MAX_VALUE};
        for (int i = 0; i < bounds.length; i++) {
            if (boundMs <= bounds[i] || bounds[i] == Long.MAX_VALUE) {
                hist[i] = count;
                break;
            }
        }
        return hist;
    }
}
