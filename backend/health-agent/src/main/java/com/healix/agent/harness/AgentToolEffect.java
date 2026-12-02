package com.healix.agent.harness;

/** 工具副作用。Phase 1 不允许 BUSINESS_WRITE（V9）。 */
public enum AgentToolEffect {
    READ_ONLY,
    TEMPORARY_WRITE,
    DRAFT_WRITE,
    BUSINESS_WRITE
}
