package com.healix.agent.observation.fulltrace;

/**
 * 完整性原因码（可多选，独立于主状态）。以 ADR v0.1 为准，不得发明同义码。
 */
public enum CompletenessReasonCode {
    MISSING_DETAIL,
    CONTEXT_LOST,
    WRITE_FAILED,
    WRITE_UNCERTAIN,
    SPAN_NOT_CLOSED,
    QUEUE_DROPPED,
    DETAILS_PENDING,
    CORE_FAILED,
    LEGACY,
    SHUTDOWN_DISCARD,
    LEDGER_LOST
}
