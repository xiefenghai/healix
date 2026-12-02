package com.healix.agent.assistant;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Optional;

/**
 * B2：体重目标进度纯计算（不查库、不访问 Spring、不判断体重记录有效性）。
 *
 * <p>公式对齐冻结 v1.2 §10.2 / 附录 D；维持偏差按 AD-4 使用 {@code abs(current - target)}。
 */
public final class GoalProgressCalculator {

    public static final String SOURCE_TABLE = "derived:GoalProgressCalculator:v1";
    public static final String VERSION = "v1";

    static final BigDecimal DIRECTION_EPS = new BigDecimal("0.05");
    private static final BigDecimal MIN_SPAN = new BigDecimal("0.1");

    private GoalProgressCalculator() {}

    public enum Direction {
        LOSE,
        GAIN,
        MAINTAIN
    }

    /** 已校验的目标快照 + 当前体重（kg）。 */
    public record Input(BigDecimal baseline, BigDecimal target, BigDecimal current) {
        public Input {
            Objects.requireNonNull(baseline, "baseline");
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(current, "current");
        }
    }

    /**
     * @param progressPct 减重/增重有值；维持为 null
     * @param remaining 减重/增重有值（kg，1 位小数）；维持为 null
     * @param drift 仅维持有值（kg，1 位小数）
     * @param reached 仅减重/增重有意义；维持为 null
     */
    public record Result(
            Direction direction,
            BigDecimal baseline,
            BigDecimal current,
            BigDecimal target,
            Integer progressPct,
            BigDecimal remaining,
            BigDecimal drift,
            Boolean reached) {}

    public static Direction directionOf(BigDecimal baseline, BigDecimal target) {
        Objects.requireNonNull(baseline, "baseline");
        Objects.requireNonNull(target, "target");
        if (baseline.subtract(target).compareTo(DIRECTION_EPS) > 0) {
            return Direction.LOSE;
        }
        if (target.subtract(baseline).compareTo(DIRECTION_EPS) > 0) {
            return Direction.GAIN;
        }
        return Direction.MAINTAIN;
    }

    public static Optional<Result> calculate(Input input) {
        if (input == null) {
            return Optional.empty();
        }
        Direction direction = directionOf(input.baseline(), input.target());
        return switch (direction) {
            case LOSE -> Optional.of(lose(input));
            case GAIN -> Optional.of(gain(input));
            case MAINTAIN -> Optional.of(maintain(input));
        };
    }

    private static Result lose(Input in) {
        BigDecimal span = in.baseline().subtract(in.target()).max(MIN_SPAN);
        BigDecimal lost = in.baseline().subtract(in.current()).max(BigDecimal.ZERO);
        int pct = clampPct(roundPct(lost, span));
        BigDecimal remaining = scale1(in.current().subtract(in.target()).max(BigDecimal.ZERO));
        boolean reached = remaining.compareTo(BigDecimal.ZERO) == 0;
        return new Result(
                Direction.LOSE, in.baseline(), in.current(), in.target(), pct, remaining, null, reached);
    }

    private static Result gain(Input in) {
        BigDecimal span = in.target().subtract(in.baseline()).max(MIN_SPAN);
        BigDecimal gained = in.current().subtract(in.baseline()).max(BigDecimal.ZERO);
        int pct = clampPct(roundPct(gained, span));
        BigDecimal remaining = scale1(in.target().subtract(in.current()).max(BigDecimal.ZERO));
        boolean reached = remaining.compareTo(BigDecimal.ZERO) == 0;
        return new Result(
                Direction.GAIN, in.baseline(), in.current(), in.target(), pct, remaining, null, reached);
    }

    private static Result maintain(Input in) {
        // AD-4：drift = abs(current - target)；不输出 progressPct / remaining
        BigDecimal drift = scale1(in.current().subtract(in.target()).abs());
        return new Result(
                Direction.MAINTAIN, in.baseline(), in.current(), in.target(), null, null, drift, null);
    }

    private static int roundPct(BigDecimal numerator, BigDecimal span) {
        BigDecimal raw = numerator
                .multiply(BigDecimal.valueOf(100))
                .divide(span, 0, RoundingMode.HALF_UP);
        return raw.intValue();
    }

    private static int clampPct(int pct) {
        return Math.min(100, Math.max(0, pct));
    }

    private static BigDecimal scale1(BigDecimal v) {
        return v.setScale(1, RoundingMode.HALF_UP);
    }
}
