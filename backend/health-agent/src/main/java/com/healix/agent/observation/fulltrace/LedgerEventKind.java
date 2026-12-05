package com.healix.agent.observation.fulltrace;

/**
 * Ledger Expect/Evidence 事件类型（幂等键组成部分）。
 */
public enum LedgerEventKind {
    /** 通用观测事件（Model/Tool/Guard 等由调用方用 id 区分）。 */
    EVENT,
    /** Trace Header 提交。 */
    HEADER,
    /** 明细持久化。 */
    DETAIL,
    /** Span 闭合证据（expect 表示需要闭合）。 */
    SPAN,
    /** 队列丢弃记录。 */
    QUEUE_DROP
}
