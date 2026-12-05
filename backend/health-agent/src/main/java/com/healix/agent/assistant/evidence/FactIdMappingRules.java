package com.healix.agent.assistant.evidence;

import java.util.Set;

/**
 * 已签收 Fact ID Mapping v0.1 中「VERIFIED 且首期可授权」规则落地表。
 *
 * <p>PENDING_MAPPING / PROPOSED / 未登记一律不授权。factId <b>字面</b>精确匹配。
 */
public final class FactIdMappingRules {

    public static final String SEMANTIC_CURRENT_VALUE = "CURRENT_VALUE";
    public static final String SEMANTIC_DELTA = "DELTA";
    public static final String SEMANTIC_GOAL_PROGRESS = "GOAL_PROGRESS";
    public static final String SEMANTIC_OTHER = "other";

    public static final String PERIOD_LAST_7_DAYS = "last_7_days";
    /** 草稿/问句出现「近30天」等；首期授权集通常无此 period → Validator PERIOD_MISMATCH。 */
    public static final String PERIOD_LAST_30_DAYS = "last_30_days";
    public static final String PERIOD_AS_OF = "as_of_observation";

    public static final String RF_WEIGHT_TREND_DELTA = "WEIGHT_TREND_DELTA";
    public static final String RF_WEIGHT_CURRENT = "WEIGHT_CURRENT";
    public static final String RF_GLUCOSE_TREND = "GLUCOSE_TREND";
    public static final String RF_GLUCOSE_CURRENT = "GLUCOSE_CURRENT";
    public static final String RF_BP_TREND = "BP_TREND";
    public static final String RF_BP_CURRENT = "BP_CURRENT";
    public static final String RF_BMI_TREND = "BMI_TREND";
    public static final String RF_GOAL_PROGRESS = "GOAL_PROGRESS";
    public static final String RF_GOAL_REMAINING = "GOAL_REMAINING";
    public static final String RF_GOAL_STATUS = "GOAL_STATUS";
    public static final String RF_PLAN_TODAY = "PLAN_TODAY";
    public static final String RF_PLAN_EXECUTION = "PLAN_EXECUTION";
    public static final String RF_CAPABILITIES = "CAPABILITIES";
    public static final String RF_SERVICE = "SERVICE";

    public static final String FID_WEIGHT_DELTA = "trend.WEIGHT.delta";
    public static final String FID_WEIGHT_LATEST = "trend.WEIGHT.latest";
    public static final String FID_WEIGHT_POINTS = "trend.WEIGHT.points";
    public static final String FID_WEIGHT_STALE = "trend.WEIGHT.stale";
    public static final String FID_GLUCOSE_DELTA = "trend.BLOOD_GLUCOSE.delta";
    public static final String FID_GLUCOSE_LATEST = "trend.BLOOD_GLUCOSE.latest";
    public static final String FID_BP_LATEST = "trend.bp.latest";
    public static final String FID_PLAN_DONE = "plan.done";
    public static final String FID_PLAN_TOTAL = "plan.total";

    /** 字面可授权的精确 factId（不含动态 goal.*）。 */
    private static final Set<String> EXACT_AUTHORIZED =
            Set.of(
                    FID_WEIGHT_DELTA,
                    FID_WEIGHT_LATEST,
                    FID_WEIGHT_POINTS,
                    FID_WEIGHT_STALE,
                    FID_GLUCOSE_DELTA,
                    FID_GLUCOSE_LATEST,
                    FID_BP_LATEST,
                    FID_PLAN_DONE,
                    FID_PLAN_TOTAL);

    /** 触发健康事实闸门的 requiredFact（不含 CAPABILITIES/SERVICE）。 */
    private static final Set<String> HEALTH_GATE_REQUIRED_FACTS =
            Set.of(
                    RF_WEIGHT_TREND_DELTA,
                    RF_WEIGHT_CURRENT,
                    RF_GLUCOSE_TREND,
                    RF_GLUCOSE_CURRENT,
                    RF_BP_TREND,
                    RF_BP_CURRENT,
                    RF_BMI_TREND,
                    RF_GOAL_PROGRESS,
                    RF_GOAL_REMAINING,
                    RF_GOAL_STATUS,
                    RF_PLAN_TODAY,
                    RF_PLAN_EXECUTION,
                    "BMI_CURRENT",
                    "VITALS_TREND",
                    "VITAL_CURRENT");

    /** 映射未批准：不得放行 sufficient。 */
    private static final Set<String> PENDING_MAPPING_REQUIRED =
            Set.of(RF_BP_TREND, RF_BMI_TREND);

    private FactIdMappingRules() {}

    public static boolean requiresHealthFactGate(Iterable<String> requiredFacts) {
        if (requiredFacts == null) {
            return false;
        }
        for (String rf : requiredFacts) {
            if (rf != null && HEALTH_GATE_REQUIRED_FACTS.contains(rf.trim())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isPendingMappingRequiredFact(String requiredFact) {
        return requiredFact != null && PENDING_MAPPING_REQUIRED.contains(requiredFact.trim());
    }

    /** 精确字面授权（大小写敏感）。 */
    public static boolean isExactAuthorizedFactId(String factId) {
        return factId != null && EXACT_AUTHORIZED.contains(factId);
    }

    /**
     * 动态 goal.* / plan.task.* 是否在已签收后缀规则内可授权。
     *
     * <p>plan.task.* 仅标题、无完成态 → <b>不</b>授权为完成证明（Mapping PENDING_MAPPING）。
     * goal.*.target 可作为 GOAL_PROGRESS 的 optional 投影，语义 other（非 CURRENT）。
     */
    public static boolean isPatternAuthorizedFactId(String factId) {
        if (factId == null || factId.isEmpty()) {
            return false;
        }
        if (isExactAuthorizedFactId(factId)) {
            return true;
        }
        return goalSuffix(factId) != null;
    }

    public static boolean isAuthorizedFactId(String factId) {
        return isExactAuthorizedFactId(factId) || goalSuffix(factId) != null;
    }

    /**
     * @return progressPct / remaining / reached / current / target / currentAt / name / direction /
     *     missing；未识别返回 null（含 PROPOSED 升格前不得当正式枚举）
     */
    public static String goalSuffix(String factId) {
        if (factId == null || !factId.startsWith("goal.")) {
            return null;
        }
        // goal.{nonEmptyKey}.{suffix}；拒绝 goal..progressPct 等空键（P3 边界收紧，非扩权）
        String rest = factId.substring("goal.".length());
        int last = rest.lastIndexOf('.');
        if (last <= 0 || last == rest.length() - 1) {
            return null;
        }
        String key = rest.substring(0, last);
        if (key.isEmpty()) {
            return null;
        }
        String suffix = rest.substring(last + 1);
        return switch (suffix) {
            case "progressPct",
                    "remaining",
                    "reached",
                    "current",
                    "currentAt",
                    "target",
                    "name",
                    "direction",
                    "missing" -> suffix;
            default -> null;
        };
    }

    public static String semanticForAuthorizedFactId(String factId) {
        if (FID_WEIGHT_DELTA.equals(factId) || FID_GLUCOSE_DELTA.equals(factId)) {
            return SEMANTIC_DELTA;
        }
        if (FID_WEIGHT_LATEST.equals(factId)
                || FID_GLUCOSE_LATEST.equals(factId)
                || FID_BP_LATEST.equals(factId)) {
            return SEMANTIC_CURRENT_VALUE;
        }
        String g = goalSuffix(factId);
        if (g == null) {
            return SEMANTIC_OTHER;
        }
        return switch (g) {
            case "current" -> SEMANTIC_CURRENT_VALUE;
            case "progressPct", "remaining", "reached" -> SEMANTIC_GOAL_PROGRESS;
            default -> SEMANTIC_OTHER;
        };
    }

    public static String metricForAuthorizedFactId(String factId) {
        if (factId == null) {
            return "";
        }
        if (factId.startsWith("trend.WEIGHT.") || goalSuffix(factId) != null && factId.contains(".current")) {
            if (FID_WEIGHT_DELTA.equals(factId)
                    || FID_WEIGHT_LATEST.equals(factId)
                    || FID_WEIGHT_POINTS.equals(factId)
                    || FID_WEIGHT_STALE.equals(factId)) {
                return "weight";
            }
            if ("current".equals(goalSuffix(factId))
                    || "target".equals(goalSuffix(factId))
                    || "remaining".equals(goalSuffix(factId))
                    || "currentAt".equals(goalSuffix(factId))) {
                return "weight";
            }
        }
        if (factId.startsWith("trend.BLOOD_GLUCOSE.") || FID_GLUCOSE_DELTA.equals(factId)) {
            return "bloodGlucose";
        }
        if (FID_BP_LATEST.equals(factId)) {
            return "bloodPressure";
        }
        if (FID_PLAN_DONE.equals(factId) || FID_PLAN_TOTAL.equals(factId)) {
            return "planExecution";
        }
        String g = goalSuffix(factId);
        if ("progressPct".equals(g) || "reached".equals(g) || "direction".equals(g) || "missing".equals(g)) {
            return "goalProgress";
        }
        if ("name".equals(g)) {
            return "other";
        }
        return "other";
    }

    public static String periodForAuthorizedFactId(String factId) {
        if (FID_WEIGHT_DELTA.equals(factId)
                || FID_GLUCOSE_DELTA.equals(factId)
                || FID_WEIGHT_POINTS.equals(factId)) {
            return PERIOD_LAST_7_DAYS;
        }
        return PERIOD_AS_OF;
    }

    /**
     * 仅 DELTA 语义且 value 可解析为有符号数时推导方向；否则 N_A。禁止从 metric 名推导。
     */
    public static FactDirection directionFromValue(String factSemantic, String value) {
        if (!SEMANTIC_DELTA.equals(factSemantic) || value == null) {
            return FactDirection.N_A;
        }
        String t = value.trim();
        if (t.isEmpty()) {
            return FactDirection.N_A;
        }
        try {
            // 允许 +1 / -1.5 / 1
            double d = Double.parseDouble(t.replace(",", ""));
            if (d > 0) {
                return FactDirection.INCREASE;
            }
            if (d < 0) {
                return FactDirection.DECREASE;
            }
            return FactDirection.STABLE;
        } catch (NumberFormatException e) {
            return FactDirection.UNKNOWN;
        }
    }

    public static boolean isPlanOverviewRequiredFact(String requiredFact) {
        return RF_PLAN_TODAY.equals(requiredFact) || RF_PLAN_EXECUTION.equals(requiredFact);
    }
}
