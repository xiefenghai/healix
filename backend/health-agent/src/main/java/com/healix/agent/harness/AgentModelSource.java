package com.healix.agent.harness;

/**
 * 模型请求来源（设计 5.1）。A1 提供枚举与来源栈；Planner 强制计数在 A4。
 */
public enum AgentModelSource {
    AGENT_PLANNER,
    TOOL_LLM_TEXT,
    TOOL_LLM_VISION,
    GENERAL_LLM
}
