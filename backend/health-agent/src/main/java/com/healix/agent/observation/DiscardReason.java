package com.healix.agent.observation;

/**
 * 一条已经离开队列、最终没有写入的明细，只能落在其中一个原因上。
 * 队列未入队的计数不在这里。
 */
public enum DiscardReason {
    /** 头因核心队列满被丢弃。指标 without_committed_header / core_dropped。 */
    CORE_DROPPED,
    /** 核心事务最终失败。指标 without_committed_header / core_txn_failed。 */
    CORE_TXN_FAILED,
    STAGING_OVERFLOW,
    HEADER_WAIT_TIMEOUT,
    SHUTDOWN,
    LATE_AFTER_WINDOW,
    STATE_MAP_FULL
}
