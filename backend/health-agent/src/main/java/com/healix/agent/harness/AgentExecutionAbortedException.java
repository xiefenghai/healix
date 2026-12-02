package com.healix.agent.harness;

/**
 * Harness 中断异常（设计 7.3）。A1 定义类型；A4/A5 起在边界抛出。
 */
public class AgentExecutionAbortedException extends RuntimeException {

    private final AgentAbortReason reason;

    public AgentExecutionAbortedException(AgentAbortReason reason, String message) {
        super(message);
        this.reason = reason == null ? AgentAbortReason.FAILED : reason;
    }

    public AgentAbortReason reason() {
        return reason;
    }
}
