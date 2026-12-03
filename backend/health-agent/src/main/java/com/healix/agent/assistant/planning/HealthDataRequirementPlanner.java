package com.healix.agent.assistant.planning;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Phase 2-C.2：健康数据需求规划（确定性）。
 *
 * <p>输入来自本轮 {@link HealthUnderstanding} 投影的 {@link HealthIntentResult} 与可信 {@code
 * inCare}；不执行 Tool、不访问 DB、不证明事实。Free/Care 仅信任调用方传入的 {@code inCare}，不解析用户自称。
 */
public final class HealthDataRequirementPlanner {

    public static final String TOOL_LIST_CAPABILITIES = "listCapabilities";
    public static final String TOOL_VITAL_TRENDS = "getVitalTrends";
    public static final String TOOL_PLAN_AND_GOALS = "getPlanAndGoals";
    public static final String TOOL_SERVICE_MODE = "getServiceMode";

    /** 稳定 Tool 顺序（去重后按此序输出）。 */
    private static final List<String> TOOL_ORDER = List.of(
            TOOL_LIST_CAPABILITIES, TOOL_VITAL_TRENDS, TOOL_PLAN_AND_GOALS, TOOL_SERVICE_MODE);

    private HealthDataRequirementPlanner() {}

    /**
     * @param intent 意图结果（可为 null → 空计划）
     * @param inCare 可信服务端上下文：是否在管
     */
    public static HealthDataRequirementPlan plan(HealthUnderstanding understanding, boolean inCare) {
        return plan(understanding == null ? null : understanding.toIntentResult(), inCare, null);
    }

    public static HealthDataRequirementPlan plan(HealthIntentResult intent, boolean inCare) {
        return plan(intent, inCare, null);
    }

    /**
     * @param topicHint 可选；本批不改变映射，仅透传占位（规划以 intent 为准）
     */
    public static HealthDataRequirementPlan plan(
            HealthIntentResult intent, boolean inCare, String topicHint) {
        if (intent == null || intent.intentKind() == HealthIntentKind.UNKNOWN) {
            return new HealthDataRequirementPlan(
                    intent == null ? HealthIntentResult.unknown(true) : intent,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    true);
        }

        LinkedHashSet<String> facts = new LinkedHashSet<>();
        LinkedHashSet<String> toolsNeeded = new LinkedHashSet<>();
        LinkedHashSet<String> unsupported = new LinkedHashSet<>();
        LinkedHashSet<String> freeHints = new LinkedHashSet<>();
        boolean needsPlanTool = false;

        for (HealthSubQuestion sq : intent.subQuestions()) {
            if (sq == null) {
                continue;
            }
            switch (sq.facet()) {
                case CAPABILITIES -> {
                    facts.add("CAPABILITIES");
                    toolsNeeded.add(TOOL_LIST_CAPABILITIES);
                }
                case SERVICE -> {
                    facts.add("SERVICE");
                    toolsNeeded.add(TOOL_SERVICE_MODE);
                }
                case TREND, DIRECTION -> {
                    facts.add(trendFact(sq.topic()));
                    toolsNeeded.add(TOOL_VITAL_TRENDS);
                }
                case CURRENT -> {
                    // Care：拉 plan 写 goal.*.current；Free：无 plan，预拉体征趋势用 trend.*.latest 回答最近记录
                    facts.add(currentFact(sq.topic()));
                    needsPlanTool = true;
                    if (!inCare && isVitalCurrentTopic(sq.topic())) {
                        toolsNeeded.add(TOOL_VITAL_TRENDS);
                    }
                }
                case GOAL_PROGRESS, GOAL_REMAINING -> {
                    facts.add(sq.facet() == HealthFacet.GOAL_REMAINING ? "GOAL_REMAINING" : "GOAL_PROGRESS");
                    needsPlanTool = true;
                }
                case STATUS -> {
                    facts.add("GOAL_STATUS");
                    needsPlanTool = true;
                }
                case PLAN_TODAY -> {
                    facts.add("PLAN_TODAY");
                    needsPlanTool = true;
                }
                case PLAN_EXECUTION -> {
                    facts.add("PLAN_EXECUTION");
                    needsPlanTool = true;
                }
                case UNSUPPORTED -> unsupported.add(unsupportedCode(sq.topic()));
                default -> {
                    // 忽略
                }
            }
        }

        if (needsPlanTool) {
            if (inCare) {
                toolsNeeded.add(TOOL_PLAN_AND_GOALS);
            } else {
                freeHints.add("FREE_SKIP_PLAN");
                // Free 已用 getVitalTrends 覆盖 CURRENT 时，不因缺 plan 把整轮标成无工具可答
                if (!toolsNeeded.contains(TOOL_VITAL_TRENDS)) {
                    unsupported.add("PLAN_AND_GOALS_REQUIRES_CARE");
                } else {
                    freeHints.add("FREE_CURRENT_VIA_TREND_LATEST");
                }
                // 不把管理方案 Tool 写入 required/prefetch
            }
        }

        List<String> requiredTools = orderTools(toolsNeeded);
        // 本批不接入 prefetch；prefetchTools = 与 required 相同的可预拉集合（Free 已剔除 plan）
        List<String> prefetchTools = List.copyOf(requiredTools);

        boolean clarification = intent.clarificationRequired() || !unsupported.isEmpty() && requiredTools.isEmpty();

        return new HealthDataRequirementPlan(
                intent,
                List.copyOf(facts),
                requiredTools,
                prefetchTools,
                List.copyOf(unsupported),
                List.copyOf(freeHints),
                clarification);
    }

    private static String trendFact(HealthTopic topic) {
        return switch (topic) {
            case WEIGHT -> "WEIGHT_TREND_DELTA";
            case BLOOD_PRESSURE -> "BP_TREND";
            case BLOOD_GLUCOSE -> "GLUCOSE_TREND";
            case BMI -> "BMI_TREND";
            default -> "VITALS_TREND";
        };
    }

    private static String currentFact(HealthTopic topic) {
        return switch (topic) {
            case WEIGHT -> "WEIGHT_CURRENT";
            case BLOOD_PRESSURE -> "BP_CURRENT";
            case BLOOD_GLUCOSE -> "GLUCOSE_CURRENT";
            default -> "VITAL_CURRENT";
        };
    }

    private static boolean isVitalCurrentTopic(HealthTopic topic) {
        return topic == HealthTopic.WEIGHT
                || topic == HealthTopic.BLOOD_PRESSURE
                || topic == HealthTopic.BLOOD_GLUCOSE
                || topic == HealthTopic.BMI;
    }

    private static String unsupportedCode(HealthTopic topic) {
        return switch (topic) {
            case DIET -> "DIET_DETAIL";
            case ASSESSMENT -> "HEALTH_ASSESSMENT";
            case REPORT -> "MANAGEMENT_REPORT";
            default -> "UNSUPPORTED_" + topic.name();
        };
    }

    private static List<String> orderTools(Set<String> needed) {
        List<String> out = new ArrayList<>();
        for (String code : TOOL_ORDER) {
            if (needed.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }
}
