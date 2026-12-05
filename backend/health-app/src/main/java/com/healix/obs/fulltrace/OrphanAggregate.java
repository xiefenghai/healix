package com.healix.obs.fulltrace;

import java.util.concurrent.atomic.AtomicLong;

/**
 * C3 / D16：无法安全归属到某一 Trace 的丢弃与拒绝，进入独立 Orphan/Aggregate。
 * <p>禁止挂到任意其它 Trace。
 */
public final class OrphanAggregate {

    private final AtomicLong queueDropOrphans = new AtomicLong();
    private final AtomicLong ledgerOpenRejected = new AtomicLong();
    private final AtomicLong ledgerRegisterRejected = new AtomicLong();
    private final AtomicLong unattributableOffers = new AtomicLong();
    private final AtomicLong bufferLostSignals = new AtomicLong();

    public void recordQueueDropOrphan(String reason) {
        queueDropOrphans.incrementAndGet();
    }

    public void recordLedgerOpenRejected() {
        ledgerOpenRejected.incrementAndGet();
    }

    public void recordLedgerRegisterRejected() {
        ledgerRegisterRejected.incrementAndGet();
    }

    public void recordUnattributableOffer() {
        unattributableOffers.incrementAndGet();
    }

    public void recordBufferLostSignal() {
        bufferLostSignals.incrementAndGet();
    }

    public long queueDropOrphans() {
        return queueDropOrphans.get();
    }

    public long ledgerOpenRejected() {
        return ledgerOpenRejected.get();
    }

    public long ledgerRegisterRejected() {
        return ledgerRegisterRejected.get();
    }

    public long unattributableOffers() {
        return unattributableOffers.get();
    }

    public long bufferLostSignals() {
        return bufferLostSignals.get();
    }

    public long total() {
        return queueDropOrphans()
                + ledgerOpenRejected()
                + ledgerRegisterRejected()
                + unattributableOffers()
                + bufferLostSignals();
    }
}
