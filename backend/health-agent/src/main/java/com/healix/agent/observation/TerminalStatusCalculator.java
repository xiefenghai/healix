package com.healix.agent.observation;

/**
 * v0.2 §9.3 的纯函数。不读库，不调用 Harness。
 * Tool / Model 的中间失败和 Token 缺失不参与分支。
 */
public final class TerminalStatusCalculator {

    public TerminalStatus decide(TerminalStatusFlags flags) {
        if (flags.replyCommitted()) {
            if (flags.outcomeBlocked()) {
                return TerminalStatus.BLOCKED;
            }
            if (flags.outcomeDegraded()) {
                return TerminalStatus.DEGRADED;
            }
            return TerminalStatus.SUCCESS;
        }
        if (flags.abortClientGone() || flags.abortSseTimeout() || flags.abortDeadline()) {
            return TerminalStatus.ABORTED;
        }
        if (flags.finalTechnicalFailure()) {
            return TerminalStatus.FAILED;
        }
        if (flags.outcomeBlocked()) {
            return TerminalStatus.BLOCKED;
        }
        if (flags.outcomeDegraded()) {
            return TerminalStatus.DEGRADED;
        }
        return TerminalStatus.SUCCESS;
    }
}
