package com.healix.agent.observation.stageio;

/**
 * Patient Agent 全链路可视化节点。仅记录真实发生的阶段；未发生不得伪造。
 */
public enum AgentStage {
    INPUT,
    PLANNER,
    PREFETCH,
    EVIDENCE_SET,
    MODEL_INPUT,
    MODEL_OUTPUT,
    GUARD,
    VALIDATOR,
    FINALIZER,
    FALLBACK,
    OUTPUT
}
