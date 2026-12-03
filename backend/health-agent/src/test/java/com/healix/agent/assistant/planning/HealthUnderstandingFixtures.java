package com.healix.agent.assistant.planning;

import java.util.List;

/** 测试用确定性理解结果（模拟模型结构化输出，不走关键词）。 */
public final class HealthUnderstandingFixtures {

    private HealthUnderstandingFixtures() {}

    public static HealthUnderstanding weightTrend() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.TREND),
                HealthTimeRange.RECENT_7_DAYS,
                false,
                "");
    }

    public static HealthUnderstanding weightDirection() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.DIRECTION),
                HealthTimeRange.RECENT_7_DAYS,
                false,
                "");
    }

    public static HealthUnderstanding weightCurrent() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.CURRENT),
                HealthTimeRange.CURRENT,
                false,
                "");
    }

    public static HealthUnderstanding weightBpTrend() {
        return new HealthUnderstanding(
                HealthIntentKind.COMPOSITE,
                List.of(HealthTopic.WEIGHT, HealthTopic.BLOOD_PRESSURE),
                List.of(HealthFacet.TREND),
                HealthTimeRange.RECENT_7_DAYS,
                false,
                "");
    }

    public static HealthUnderstanding trendAndGoalProgress() {
        return new HealthUnderstanding(
                HealthIntentKind.COMPOSITE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.TREND, HealthFacet.GOAL_PROGRESS),
                HealthTimeRange.RECENT_7_DAYS,
                false,
                "");
    }

    public static HealthUnderstanding goalRemaining() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.GOAL_REMAINING),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding goalProgress() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.GOAL_PROGRESS),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding status() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.WEIGHT),
                List.of(HealthFacet.STATUS),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding planToday() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.PLAN),
                List.of(HealthFacet.PLAN_TODAY),
                HealthTimeRange.CURRENT,
                false,
                "");
    }

    public static HealthUnderstanding planExecution() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.PLAN),
                List.of(HealthFacet.PLAN_EXECUTION),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding service() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.SERVICE),
                List.of(HealthFacet.SERVICE),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding capabilities() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.CAPABILITIES),
                List.of(HealthFacet.CAPABILITIES),
                HealthTimeRange.UNSPECIFIED,
                false,
                "");
    }

    public static HealthUnderstanding bpTrend() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.BLOOD_PRESSURE),
                List.of(HealthFacet.TREND),
                HealthTimeRange.RECENT_7_DAYS,
                false,
                "");
    }

    public static HealthUnderstanding dietUnsupported() {
        return new HealthUnderstanding(
                HealthIntentKind.SINGLE,
                List.of(HealthTopic.DIET),
                List.of(HealthFacet.UNSUPPORTED),
                HealthTimeRange.UNSPECIFIED,
                true,
                "unsupported_diet");
    }

    public static HealthUnderstanding vague() {
        return HealthUnderstanding.unknown(true, "vague_or_unclear");
    }

    /** C3 Runner 测试：按问句返回固定理解（模拟模型，非关键词引擎）。 */
    public static HealthUnderstanding forMessage(String msg) {
        if (msg == null) {
            return vague();
        }
        String m = msg.trim();
        if (m.contains("体重和血压") && m.contains("变化")) {
            return weightBpTrend();
        }
        if (m.contains("体重血压血糖")) {
            return HealthUnderstanding.unknown(true, "too_many_subquestions");
        }
        if ((m.contains("变化") && m.contains("目标")) || (m.contains("趋势") && m.contains("目标"))) {
            return trendAndGoalProgress();
        }
        if (m.contains("你能帮我做什么") && (m.contains("服务") || m.contains("体重"))) {
            return new HealthUnderstanding(
                    HealthIntentKind.COMPOSITE,
                    List.of(HealthTopic.CAPABILITIES, HealthTopic.SERVICE, HealthTopic.WEIGHT),
                    List.of(HealthFacet.CAPABILITIES, HealthFacet.SERVICE, HealthFacet.TREND),
                    HealthTimeRange.RECENT_7_DAYS,
                    false,
                    "");
        }
        if (m.contains("距离目标") || m.contains("还差")) {
            return goalRemaining();
        }
        if (m.contains("完成多少")
                || m.contains("完成了多少")
                || m.contains("完成情况")
                || m.contains("进度")) {
            return goalProgress();
        }
        if (m.contains("执行") && (m.contains("计划") || m.contains("方案") || m.contains("打卡"))) {
            return planExecution();
        }
        if (m.contains("达标")) {
            return status();
        }
        if (m.contains("今天") && (m.contains("任务") || m.contains("健康任务"))) {
            return planToday();
        }
        if (m.contains("饮食")) {
            return dietUnsupported();
        }
        if (m.contains("服务") && (m.contains("状态") || m.contains("什么"))) {
            return service();
        }
        if (m.contains("能帮我做什么") || m.contains("能做什么")) {
            return capabilities();
        }
        if (m.contains("血压") && (m.contains("变化") || m.contains("趋势"))) {
            return bpTrend();
        }
        if (m.contains("增加") || m.contains("减少") || m.contains("变重") || m.contains("上升") || m.contains("下降")) {
            if (m.contains("体重")) {
                return weightDirection();
            }
        }
        if (m.contains("体重") && (m.contains("变化") || m.contains("趋势"))) {
            return weightTrend();
        }
        if ((m.contains("现在") || m.contains("当前") || m.contains("最近一次") || m.contains("最近一条"))
                && m.contains("体重")) {
            return weightCurrent();
        }
        if (m.contains("体重")
                && (m.contains("是多少") || m.contains("多少"))
                && !m.contains("变化")
                && !m.contains("趋势")
                && !m.contains("差")) {
            return weightCurrent();
        }
        if (m.contains("身体怎么样") || m.contains("身体状态") || m.contains("最近怎么样")) {
            return vague();
        }
        if (m.contains("那血压") || m.contains("血压呢")) {
            return vague();
        }
        if (m.contains("你好") || m.startsWith("嗨")) {
            return capabilities();
        }
        if (m.contains("目标呢") || "PLAN".equalsIgnoreCase(m)) {
            return vague();
        }
        if (m.contains("比昨天")) {
            return weightDirection();
        }
        return vague();
    }
}
