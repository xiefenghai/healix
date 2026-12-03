package com.healix.agent.assistant.planning;

/** 问题语义面（业务规划用）。 */
public enum HealthFacet {
    TREND,
    /** 趋势方向（增减）；规划取数与 {@link #TREND} 相同。 */
    DIRECTION,
    CURRENT,
    GOAL_PROGRESS,
    GOAL_REMAINING,
    /** 是否达标；规划拉 plan/goals。 */
    STATUS,
    PLAN_TODAY,
    PLAN_EXECUTION,
    SERVICE,
    CAPABILITIES,
    UNSUPPORTED
}
