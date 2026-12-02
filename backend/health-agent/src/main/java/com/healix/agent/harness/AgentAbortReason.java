package com.healix.agent.harness;

/**
 * 执行中断 / 结束原因码（设计 6.4、6.5、7.3）。
 * A1 用于生命周期收尾与日志；强制拦截在 A4/A5。
 */
public enum AgentAbortReason {
    NONE,
    COMPLETED,
    PLANNER_REQUESTS,
    TOOL_ROUNDS,
    TOOL_CALLS,
    DEADLINE,
    CLIENT_GONE,
    SSE_TIMEOUT,
    CONTEXT_MISSING,
    CONTEXT_MISMATCH,
    TOOL_NOT_FOUND,
    TOOL_NOT_ALLOWED,
    FAILED,
    EARLY_RETURN
}
