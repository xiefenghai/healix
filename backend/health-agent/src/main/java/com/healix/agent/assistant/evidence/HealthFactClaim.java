package com.healix.agent.assistant.evidence;

/**
 * 从草稿中抽取出的可枚举健康事实断言（P1-b）。
 *
 * @param approximate 展示层约数标记（约/大概/左右）；仅影响数值比对容差，不放宽授权集
 */
public record HealthFactClaim(
        String metric,
        String factSemantic,
        String value,
        String unit,
        FactDirection direction,
        String periodHint,
        String rawSpan,
        boolean determinate,
        boolean approximate) {

    public HealthFactClaim {
        metric = metric == null ? "" : metric;
        factSemantic = factSemantic == null ? "" : factSemantic;
        value = value == null ? "" : value;
        unit = unit == null ? "" : unit;
        direction = direction == null ? FactDirection.N_A : direction;
        periodHint = periodHint == null ? "" : periodHint;
        rawSpan = rawSpan == null ? "" : rawSpan;
    }

    /** 兼容旧调用：非约数。 */
    public HealthFactClaim(
            String metric,
            String factSemantic,
            String value,
            String unit,
            FactDirection direction,
            String periodHint,
            String rawSpan,
            boolean determinate) {
        this(metric, factSemantic, value, unit, direction, periodHint, rawSpan, determinate, false);
    }
}
