package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

/** Phase 1-B · B2：GoalProgressCalculator 对照 v1.2 附录 D。 */
class GoalProgressCalculatorTest {

    @Test
    void g1_lose_basic() {
        var r = calc(80, 75, 78);
        assertEquals(GoalProgressCalculator.Direction.LOSE, r.direction());
        assertEquals(40, r.progressPct());
        assertEquals("3.0", r.remaining().toPlainString());
        assertFalse(r.reached());
        assertNull(r.drift());
    }

    @Test
    void g2_lose_reached() {
        var r = calc(80, 75, 74.6);
        assertEquals(100, r.progressPct());
        assertEquals("0.0", r.remaining().toPlainString());
        assertTrue(r.reached());
    }

    @Test
    void g3_lose_pctClampedToZero() {
        var r = calc(80, 75, 81);
        assertEquals(0, r.progressPct());
        assertEquals("6.0", r.remaining().toPlainString());
        assertFalse(r.reached());
    }

    @Test
    void g4_gain_basic() {
        var r = calc(50, 55, 52);
        assertEquals(GoalProgressCalculator.Direction.GAIN, r.direction());
        assertEquals(40, r.progressPct());
        assertEquals("3.0", r.remaining().toPlainString());
    }

    @Test
    void g5_gain_reached() {
        var r = calc(50, 55, 55.2);
        assertEquals(100, r.progressPct());
        assertEquals("0.0", r.remaining().toPlainString());
        assertTrue(r.reached());
    }

    @Test
    void g6_maintain_driftUsesCurrentMinusTarget() {
        var r = calc(60, 60, 60.9);
        assertEquals(GoalProgressCalculator.Direction.MAINTAIN, r.direction());
        assertEquals("0.9", r.drift().toPlainString());
        assertNull(r.progressPct());
        assertNull(r.remaining());
        assertNull(r.reached());
    }

    @Test
    void g7_maintain_withinEps() {
        assertEquals(
                GoalProgressCalculator.Direction.MAINTAIN,
                GoalProgressCalculator.directionOf(bd(60), bd("60.04")));
    }

    @Test
    void g8_lose_justAboveEps() {
        assertEquals(
                GoalProgressCalculator.Direction.LOSE,
                GoalProgressCalculator.directionOf(bd(80), bd("79.94")));
    }

    @Test
    void g9_lose_halfProgress() {
        var r = calc(80, 79.9, 79.95);
        assertEquals(50, r.progressPct());
    }

    @Test
    void g10_lose_decimalRemaining() {
        var r = calc(80, 75, 77.25);
        assertEquals("2.3", r.remaining().toPlainString());
        assertEquals(55, r.progressPct());
    }

    @Test
    void g11_lose_pctRoundsToOne() {
        var r = calc(80, 70, 79.95);
        assertEquals(1, r.progressPct());
    }

    @Test
    void remainingNonNegativeAndReachedConsistent() {
        var below = calc(80, 75, 70);
        assertTrue(below.remaining().compareTo(BigDecimal.ZERO) >= 0);
        assertEquals(below.remaining().compareTo(BigDecimal.ZERO) == 0, below.reached());

        var above = calc(80, 75, 90);
        assertTrue(above.remaining().compareTo(BigDecimal.ZERO) > 0);
        assertFalse(above.reached());
    }

    @Test
    void progressPctClampedAt100() {
        var r = calc(80, 75, 60);
        assertEquals(100, r.progressPct());
    }

    private static GoalProgressCalculator.Result calc(double b, double t, double c) {
        return GoalProgressCalculator.calculate(
                        new GoalProgressCalculator.Input(bd(b), bd(t), bd(c)))
                .orElseThrow();
    }

    private static BigDecimal bd(double v) {
        return BigDecimal.valueOf(v);
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
