package com.healix.agent.observation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import org.junit.jupiter.api.Test;

class RetentionPolicyTest {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void december2026RawAndHourlyBoundaries() {
        YearMonth december = YearMonth.of(2026, 12);
        Instant january30 = at(2027, 1, 30, 0, 0, 0);
        Instant january31 = at(2027, 1, 31, 0, 0, 0);
        Instant june30 = at(2027, 6, 30, 0, 0, 0);
        assertFalse(RetentionPolicy.mayDrop(january30, december, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        assertFalse(RetentionPolicy.mayDrop(january31.minusMillis(1), december, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        assertTrue(RetentionPolicy.mayDrop(january31, december, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        assertFalse(RetentionPolicy.mayDrop(june30.minusMillis(1), december, ObservationLimits.HOURLY_RETENTION_DAYS, SHANGHAI));
        assertTrue(RetentionPolicy.mayDrop(june30, december, ObservationLimits.HOURLY_RETENTION_DAYS, SHANGHAI));

        Instant lastMoment = at(2026, 12, 31, 23, 59, 59);
        assertEquals(Duration.ofHours(30L * 24).plusSeconds(1),
                RetentionPolicy.elapsedAtThreshold(lastMoment, december, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        Instant firstMoment = at(2026, 12, 1, 0, 0, 0);
        assertEquals(Duration.ofHours(61L * 24),
                RetentionPolicy.elapsedAtThreshold(firstMoment, december, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        assertEquals(Duration.ofHours(211L * 24),
                RetentionPolicy.elapsedAtThreshold(firstMoment, december, ObservationLimits.HOURLY_RETENTION_DAYS, SHANGHAI));
    }

    @Test
    void february2026NonLeapMaxIs58And208Days() {
        YearMonth february = YearMonth.of(2026, 2);
        Instant first = at(2026, 2, 1, 0, 0, 0);
        assertEquals(Duration.ofHours(58L * 24),
                RetentionPolicy.elapsedAtThreshold(first, february, ObservationLimits.RAW_RETENTION_DAYS, SHANGHAI));
        assertEquals(Duration.ofHours(208L * 24),
                RetentionPolicy.elapsedAtThreshold(first, february, ObservationLimits.HOURLY_RETENTION_DAYS, SHANGHAI));
    }

    private static Instant at(int year, int month, int day, int hour, int minute, int second) {
        return ZonedDateTime.of(year, month, day, hour, minute, second, 0, SHANGHAI).toInstant();
    }
}
