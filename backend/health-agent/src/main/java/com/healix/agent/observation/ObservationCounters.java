package com.healix.agent.observation;

/**
 * 进程内计数。本批不注册 Micrometer，也不暴露 Actuator。
 * 队列满与入队后丢弃分开计。
 */
public final class ObservationCounters {

    private long queueDroppedCore;
    private long queueDroppedKeep;
    private long queueDroppedSample;
    private long withoutHeaderCoreDropped;
    private long withoutHeaderTxnFailed;
    private long stagingOverflow;
    private long headerWaitTimeout;
    private long shutdown;
    private long lateAfterWindow;
    private long stateMapFull;

    void add(DiscardReason reason) {
        switch (reason) {
            case CORE_DROPPED -> withoutHeaderCoreDropped++;
            case CORE_TXN_FAILED -> withoutHeaderTxnFailed++;
            case STAGING_OVERFLOW -> stagingOverflow++;
            case HEADER_WAIT_TIMEOUT -> headerWaitTimeout++;
            case SHUTDOWN -> shutdown++;
            case LATE_AFTER_WINDOW -> lateAfterWindow++;
            case STATE_MAP_FULL -> stateMapFull++;
        }
    }

    void addQueueFull(QueueKind kind) {
        switch (kind) {
            case CORE -> queueDroppedCore++;
            case DETAIL_KEEP -> queueDroppedKeep++;
            case DETAIL_SAMPLE -> queueDroppedSample++;
        }
    }

    public long queueDroppedCore() {
        return queueDroppedCore;
    }

    public long queueDroppedKeep() {
        return queueDroppedKeep;
    }

    public long queueDroppedSample() {
        return queueDroppedSample;
    }

    public long withoutHeaderCoreDropped() {
        return withoutHeaderCoreDropped;
    }

    public long withoutHeaderTxnFailed() {
        return withoutHeaderTxnFailed;
    }

    public long stagingOverflow() {
        return stagingOverflow;
    }

    public long headerWaitTimeout() {
        return headerWaitTimeout;
    }

    public long shutdown() {
        return shutdown;
    }

    public long lateAfterWindow() {
        return lateAfterWindow;
    }

    public long stateMapFull() {
        return stateMapFull;
    }

    /** 入队后的丢弃合计。不含队列满计数。 */
    public long memoryAndHeaderDiscardTotal() {
        return withoutHeaderCoreDropped
                + withoutHeaderTxnFailed
                + stagingOverflow
                + headerWaitTimeout
                + shutdown
                + lateAfterWindow
                + stateMapFull;
    }
}
