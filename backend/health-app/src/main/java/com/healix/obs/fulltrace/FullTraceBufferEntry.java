package com.healix.obs.fulltrace;

import com.healix.obs.collection.CollectionProfile;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Bridge-owned Full Trace TraceBuffer 条目（Survey R2-FINAL）。
 * 与 Sidecar 生产 TraceBuffer 并存：此处钉扎 Profile / 关闭态，不做 Expect 账本。
 */
public final class FullTraceBufferEntry {

    private final String traceId;
    private final CollectionProfile collectionProfile;
    private final long openedAtMs;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final AtomicBoolean lost = new AtomicBoolean(false);
    private volatile String closeReason;

    public FullTraceBufferEntry(String traceId, CollectionProfile collectionProfile, long openedAtMs) {
        this.traceId = Objects.requireNonNull(traceId);
        this.collectionProfile = Objects.requireNonNull(collectionProfile);
        this.openedAtMs = openedAtMs;
    }

    public String traceId() {
        return traceId;
    }

    public CollectionProfile collectionProfile() {
        return collectionProfile;
    }

    public long openedAtMs() {
        return openedAtMs;
    }

    public boolean closed() {
        return closed.get();
    }

    public boolean lost() {
        return lost.get();
    }

    public String closeReason() {
        return closeReason;
    }

    public void markClosed(String reason) {
        closeReason = reason;
        closed.set(true);
    }

    public void markLost() {
        lost.set(true);
    }
}
