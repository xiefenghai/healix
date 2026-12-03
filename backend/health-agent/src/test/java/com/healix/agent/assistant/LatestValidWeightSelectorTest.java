package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Phase 1-B · B2：AD-1 / AD-3 / AD-5 体重有效性筛选。 */
class LatestValidWeightSelectorTest {

    private static final LocalDateTime AS_OF = LocalDateTime.of(2026, 12, 2, 12, 0);

    @Test
    void latestValidAccepted() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(76, "kg", AS_OF.minusHours(1), "v1"),
                c(77, "kg", AS_OF.minusDays(2), "v2"));
        var hit = LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow();
        assertEquals("v1", hit.sourceId());
        assertEquals(0, hit.valueKg().compareTo(BigDecimal.valueOf(76)));
    }

    @Test
    void skipInvalidThenFallbackEarlierValid() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                cNull("kg", AS_OF.minusHours(1), "bad-null"),
                new LatestValidWeightSelector.SimpleCandidate(
                        BigDecimal.valueOf(75), "斤", AS_OF.minusHours(2), "bad-jin"),
                c(76, "kg", AS_OF.minusDays(2), "good"));
        var hit = LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow();
        assertEquals("good", hit.sourceId());
    }

    @Test
    void noValidInWindow() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                cNull("kg", AS_OF.minusDays(1), "n1"),
                c(70, "斤", AS_OF.minusDays(2), "n2"));
        assertTrue(LatestValidWeightSelector.selectLatestValid(rows, AS_OF).isEmpty());
    }

    @Test
    void futureBeyondFiveMinutesSkipped() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(75, "kg", AS_OF.plusMinutes(6), "future"),
                c(76, "kg", AS_OF.minusDays(1), "ok"));
        assertEquals("ok", LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow().sourceId());
    }

    @Test
    void futureWithinFiveMinutesAccepted() {
        List<LatestValidWeightSelector.WeightCandidate> rows =
                List.of(c(75, "kg", AS_OF.plusMinutes(5), "edge"));
        assertEquals("edge", LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow().sourceId());
    }

    @Test
    void sameRecordedAtPrefersEarlierInList_pkDescContract() {
        // 调用方须保证同 recorded_at 时 pk 更大的在前；selector 取第一条有效
        LocalDateTime t = AS_OF.minusHours(3);
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(80, "kg", t, "pk-high"),
                c(79, "kg", t, "pk-low"));
        assertEquals("pk-high", LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow().sourceId());
    }

    @Test
    void units_kg_jin_empty_unknown() {
        assertEquals(Optional.of("kg"), LatestValidWeightSelector.normalizeWeightUnit("kg"));
        assertEquals(Optional.of("kg"), LatestValidWeightSelector.normalizeWeightUnit("公斤"));
        assertTrue(LatestValidWeightSelector.normalizeWeightUnit("斤").isEmpty());
        assertTrue(LatestValidWeightSelector.normalizeWeightUnit(null).isEmpty());
        assertTrue(LatestValidWeightSelector.normalizeWeightUnit("").isEmpty());
        assertTrue(LatestValidWeightSelector.normalizeWeightUnit("lb").isEmpty());
    }

    /** Phase 2-B：斤/空/未知单位记录不得被选为 B2 当前有效体重。 */
    @Test
    void jinEmptyUnknown_notSelectedAsValidCurrent() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(140, "斤", AS_OF.minusHours(1), "jin"),
                new LatestValidWeightSelector.SimpleCandidate(
                        BigDecimal.valueOf(70), "", AS_OF.minusHours(2), "empty-unit"),
                new LatestValidWeightSelector.SimpleCandidate(
                        BigDecimal.valueOf(70), null, AS_OF.minusHours(3), "null-unit"),
                c(70, "lb", AS_OF.minusHours(4), "lb"));
        assertTrue(LatestValidWeightSelector.selectLatestValid(rows, AS_OF).isEmpty());
    }

    @Test
    void vitalValueRules_boundsAccepted() {
        assertEquals(
                "lo",
                LatestValidWeightSelector.selectLatestValid(
                                List.of(c(20, "kg", AS_OF.minusHours(1), "lo")), AS_OF)
                        .orElseThrow()
                        .sourceId());
        assertEquals(
                "hi",
                LatestValidWeightSelector.selectLatestValid(
                                List.of(c(300, "kg", AS_OF.minusHours(1), "hi")), AS_OF)
                        .orElseThrow()
                        .sourceId());
    }

    @Test
    void vitalValueRules_outOfRangeSkipped() {
        assertTrue(LatestValidWeightSelector.selectLatestValid(
                        List.of(c(19.99, "kg", AS_OF.minusHours(1), "low")), AS_OF)
                .isEmpty());
        assertTrue(LatestValidWeightSelector.selectLatestValid(
                        List.of(c(300.01, "kg", AS_OF.minusHours(1), "high")), AS_OF)
                .isEmpty());
        assertTrue(LatestValidWeightSelector.selectLatestValid(
                        List.of(c(0, "kg", AS_OF.minusHours(1), "zero")), AS_OF)
                .isEmpty());
        assertTrue(LatestValidWeightSelector.selectLatestValid(
                        List.of(c(-5, "kg", AS_OF.minusHours(1), "neg")), AS_OF)
                .isEmpty());
    }

    @Test
    void outOfRangeLatestFallsBackToEarlierValid() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(15, "kg", AS_OF.minusHours(1), "bad-low"),
                c(0, "kg", AS_OF.minusHours(2), "bad-zero"),
                c(76, "kg", AS_OF.minusDays(2), "good"));
        assertEquals(
                "good",
                LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow().sourceId());
    }

    @Test
    void allOutOfRangeInWindow_noSelection() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                c(10, "kg", AS_OF.minusDays(1), "a"),
                c(400, "kg", AS_OF.minusDays(2), "b"));
        assertTrue(LatestValidWeightSelector.selectLatestValid(rows, AS_OF).isEmpty());
    }

    @Test
    void recordedAtNullSkipped() {
        List<LatestValidWeightSelector.WeightCandidate> rows = List.of(
                new LatestValidWeightSelector.SimpleCandidate(
                        BigDecimal.valueOf(75), "kg", null, "null-at"),
                c(76, "kg", AS_OF.minusDays(1), "ok"));
        assertEquals(
                "ok",
                LatestValidWeightSelector.selectLatestValid(rows, AS_OF).orElseThrow().sourceId());
    }

    @Test
    void windowBoundary_exactly14DaysIncluded_15DaysExcluded() {
        LocalDateTime exactly14 = AS_OF.minusDays(14);
        LocalDateTime day15 = AS_OF.minusDays(15);
        assertEquals(
                "d14",
                LatestValidWeightSelector.selectLatestValid(
                                List.of(c(75, "kg", exactly14, "d14")), AS_OF)
                        .orElseThrow()
                        .sourceId());
        assertTrue(LatestValidWeightSelector.selectLatestValid(
                        List.of(c(75, "kg", day15, "d15")), AS_OF)
                .isEmpty());
        // 最新越界时回退到窗内有效
        assertEquals(
                "d14",
                LatestValidWeightSelector.selectLatestValid(
                                List.of(c(80, "kg", day15, "old"), c(75, "kg", exactly14, "d14")), AS_OF)
                        .orElseThrow()
                        .sourceId());
    }

    @Test
    void limitTruncationWouldMissValid_butFullCandidateListFindsIt() {
        // 模拟「固定 LIMIT=2 会丢掉更早有效记录」：全量候选仍能找到
        List<LatestValidWeightSelector.WeightCandidate> full = new ArrayList<>();
        full.add(cNull("kg", AS_OF.minusHours(1), "inv1"));
        full.add(c(70, "斤", AS_OF.minusHours(2), "inv2"));
        for (int i = 0; i < 50; i++) {
            full.add(cNull("kg", AS_OF.minusHours(3).minusMinutes(i), "pad-" + i));
        }
        full.add(c(76.5, "kg", AS_OF.minusDays(3), "deep-valid"));

        List<LatestValidWeightSelector.WeightCandidate> truncated = full.subList(0, 2);
        assertTrue(LatestValidWeightSelector.selectLatestValid(truncated, AS_OF).isEmpty());
        assertEquals(
                "deep-valid",
                LatestValidWeightSelector.selectLatestValid(full, AS_OF).orElseThrow().sourceId());
    }

    private static LatestValidWeightSelector.SimpleCandidate c(
            double value, String unit, LocalDateTime at, String id) {
        return new LatestValidWeightSelector.SimpleCandidate(BigDecimal.valueOf(value), unit, at, id);
    }

    private static LatestValidWeightSelector.SimpleCandidate cNull(
            String unit, LocalDateTime at, String id) {
        return new LatestValidWeightSelector.SimpleCandidate(null, unit, at, id);
    }
}
