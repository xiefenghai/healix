package com.healix.agent.harness;

/**
 * 一次执行的预算配置（设计 6.2）。
 * 数值按 B/C 初值固定；{@code enforce} 由 {@code healix.agent.harness.enforce} 注入（A3 默认 false）。
 */
public record AgentExecutionBudget(
        int maxToolRounds,
        int maxPlannerRequests,
        int maxToolCalls,
        long deadlineMs,
        int softNestedLlmRequests,
        int softVisionRequests,
        int softTotalModelRequests,
        boolean enforce) {

    /** A3 观测模式默认：{@code enforce=false}。 */
    public static AgentExecutionBudget forCareCopilot() {
        return forCareCopilot(false);
    }

    public static AgentExecutionBudget forCareCopilot(boolean enforce) {
        return new AgentExecutionBudget(4, 5, 4, 100_000L, 6, 4, 12, enforce);
    }

    /** A3 观测模式默认：{@code enforce=false}。 */
    public static AgentExecutionBudget forPatient() {
        return forPatient(false);
    }

    public static AgentExecutionBudget forPatient(boolean enforce) {
        return new AgentExecutionBudget(3, 4, 4, 120_000L, 0, 0, 4, enforce);
    }
}
