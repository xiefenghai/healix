package com.healix.agent.observation.fulltrace;

/**
 * Trace 观测完整性主状态（单选）。
 *
 * <p>与业务 {@code TerminalStatus}（SUCCESS/FAILED/...）正交，不得混用。
 */
public enum CompletenessStatus {
    COMPLETE,
    PARTIAL,
    UNKNOWN
}
