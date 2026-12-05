package com.healix.obs;

import java.util.concurrent.atomic.AtomicLong;

/**
 * 观测写入侧进程计数。本批不注册 Micrometer；批次后续再挂 Actuator。
 */
public final class ObsWriteCounters {

    private final AtomicLong writeFail = new AtomicLong();
    private final AtomicLong attributionConflict = new AtomicLong();
    private final AtomicLong detailShutdownDiscarded = new AtomicLong();

    public void incrementWriteFail() {
        writeFail.incrementAndGet();
    }

    public void incrementAttributionConflict() {
        attributionConflict.incrementAndGet();
    }

    public void addDetailShutdownDiscarded(int count) {
        if (count > 0) {
            detailShutdownDiscarded.addAndGet(count);
        }
    }

    public long writeFail() {
        return writeFail.get();
    }

    public long attributionConflict() {
        return attributionConflict.get();
    }

    /** 已 COMMITTED 进入写缓冲、但 shutdown 时未刷库而丢弃的条数。 */
    public long detailShutdownDiscarded() {
        return detailShutdownDiscarded.get();
    }
}
