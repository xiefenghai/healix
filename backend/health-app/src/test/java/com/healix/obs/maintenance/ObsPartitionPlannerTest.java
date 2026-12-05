package com.healix.obs.maintenance;

import com.healix.agent.observation.ObservationLimits;
import com.healix.agent.observation.RetentionPolicy;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 纯函数单元测试。 */
class ObsPartitionPlannerTest {

    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");

    @Test
    void ensureCoversCurrentPlusThreeMonths() {
        Clock clock = fixed(2026, 12, 4, 12, 0);
        assertEquals(
                List.of(
                        YearMonth.of(2026, 12),
                        YearMonth.of(2027, 1),
                        YearMonth.of(2027, 2),
                        YearMonth.of(2027, 3)),
                ObsPartitionPlanner.monthsToEnsure(clock));
    }

    @Test
    void ensureCrossesYearBoundary() {
        Clock clock = fixed(2026, 11, 15, 0, 0);
        assertEquals(
                List.of(
                        YearMonth.of(2026, 11),
                        YearMonth.of(2026, 12),
                        YearMonth.of(2027, 1),
                        YearMonth.of(2027, 2)),
                ObsPartitionPlanner.monthsToEnsure(clock));
    }

    @Test
    void missingMonthsOnlyFutureGapsInOrder() {
        Clock clock = fixed(2026, 12, 4, 0, 0);
        Set<YearMonth> existing = Set.of(YearMonth.of(2026, 12), YearMonth.of(2027, 2));
        assertEquals(
                List.of(YearMonth.of(2027, 1), YearMonth.of(2027, 3)),
                ObsPartitionPlanner.missingMonthsToAdd(clock, existing));
    }

    @Test
    void noMissingWhenFullyCovered() {
        Clock clock = fixed(2026, 12, 4, 0, 0);
        Set<YearMonth> existing = Set.copyOf(ObsPartitionPlanner.monthsToEnsure(clock));
        assertTrue(ObsPartitionPlanner.missingMonthsToAdd(clock, existing).isEmpty());
    }

    @Test
    void partitionNameAndLessThanAreMonthStartBoundaries() {
        YearMonth m = YearMonth.of(2026, 12);
        assertEquals("p202612", ObsPartitionNames.partitionName(m));
        assertEquals("2027-01-01 00:00:00", ObsPartitionNames.lessThanLiteral(m));
        assertEquals(m, ObsPartitionNames.parsePartitionName("p202612"));
        assertFalse(ObsPartitionNames.lessThanLiteral(m).contains("MAXVALUE"));
    }

    @Test
    void invalidPartitionNameRejected() {
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionNames.requireValidPartitionName("p20261"));
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionNames.requireValidPartitionName("MAXVALUE"));
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionNames.requireValidPartitionName("p2026';DROP"));
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionTable.requireKnown("users"));
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionTable.requireKnown("obs_trace_lookup"));
    }

    @Test
    void rawDropBoundaryMatchesRetentionPolicyB1() {
        YearMonth december = YearMonth.of(2026, 12);
        Instant jan30 = Zoned(2027, 1, 30, 0, 0);
        Instant jan31 = Zoned(2027, 1, 31, 0, 0);
        assertFalse(RetentionPolicy.mayDrop(jan30, december, ObservationLimits.RAW_RETENTION_DAYS, SH));
        assertTrue(RetentionPolicy.mayDrop(jan31, december, ObservationLimits.RAW_RETENTION_DAYS, SH));
        Set<YearMonth> existing = Set.of(december, YearMonth.of(2027, 1));
        assertTrue(ObsPartitionPlanner.droppableMonths(jan30, SH, existing, ObsPartitionTable.RetentionKind.RAW)
                .isEmpty());
        assertEquals(
                List.of(december),
                ObsPartitionPlanner.droppableMonths(jan31, SH, existing, ObsPartitionTable.RetentionKind.RAW));
    }

    @Test
    void hourlyDropBoundaryB4() {
        YearMonth december = YearMonth.of(2026, 12);
        Instant june29 = Zoned(2027, 6, 29, 23, 59);
        Instant june30 = Zoned(2027, 6, 30, 0, 0);
        Set<YearMonth> existing = Set.of(december);
        assertTrue(ObsPartitionPlanner
                .droppableMonths(june29, SH, existing, ObsPartitionTable.RetentionKind.HOURLY)
                .isEmpty());
        assertEquals(
                List.of(december),
                ObsPartitionPlanner.droppableMonths(
                        june30, SH, existing, ObsPartitionTable.RetentionKind.HOURLY));
    }

    @Test
    void doesNotDropCurrentOrFutureMonth() {
        Clock clock = fixed(2027, 1, 31, 12, 0);
        Instant now = clock.instant();
        Set<YearMonth> existing = Set.of(
                YearMonth.of(2026, 12),
                YearMonth.of(2027, 1),
                YearMonth.of(2027, 2));
        List<YearMonth> droppable =
                ObsPartitionPlanner.droppableMonths(now, SH, existing, ObsPartitionTable.RetentionKind.RAW);
        assertEquals(List.of(YearMonth.of(2026, 12)), droppable);
        assertFalse(droppable.contains(YearMonth.of(2027, 1)));
        assertFalse(droppable.contains(YearMonth.of(2027, 2)));
    }

    @Test
    void incompleteMonthNotDroppableOneMsBeforeThreshold() {
        YearMonth december = YearMonth.of(2026, 12);
        Instant justBefore = Zoned(2027, 1, 31, 0, 0).minusMillis(1);
        assertFalse(RetentionPolicy.mayDrop(justBefore, december, ObservationLimits.RAW_RETENTION_DAYS, SH));
    }

    private static Clock fixed(int y, int m, int d, int h, int min) {
        Instant instant = LocalDateTime.of(y, m, d, h, min).atZone(SH).toInstant();
        return Clock.fixed(instant, SH);
    }

    private static Instant Zoned(int y, int m, int d, int h, int min) {
        return LocalDateTime.of(y, m, d, h, min).atZone(SH).toInstant();
    }
}
