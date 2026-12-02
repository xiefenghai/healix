package com.healix.agent.assistant;

/**
 * AD-FACT-01 R10-Lite：用户问题对事实字段的需求（确定性枚举，非 LLM 意图）。
 */
public enum AnswerRequirement {
    CURRENT_VALUE,
    TREND,
    GOAL_PROGRESS,
    GOAL_REMAINING,
    STATUS,
    UNKNOWN
}
