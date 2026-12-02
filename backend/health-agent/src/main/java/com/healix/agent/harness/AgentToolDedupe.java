package com.healix.agent.harness;

/** 去重策略。Phase 1 不启用 IDEMPOTENT（V9）。 */
public enum AgentToolDedupe {
    NONE,
    SAME_TURN,
    IDEMPOTENT
}
