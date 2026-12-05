package com.healix.obs.fulltrace;

import com.healix.obs.collection.CollectionProfile;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Bridge-owned 有界 Full Trace TraceBuffer。 */
public final class FullTraceBuffer {

    private final ConcurrentMap<String, FullTraceBufferEntry> entries = new ConcurrentHashMap<>();
    private final int maxEntries;

    public FullTraceBuffer(int maxEntries) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be > 0");
        }
        this.maxEntries = maxEntries;
    }

    public Optional<FullTraceBufferEntry> open(String traceId, CollectionProfile profile, long openedAtMs) {
        if (entries.size() >= maxEntries && !entries.containsKey(traceId)) {
            return Optional.empty();
        }
        FullTraceBufferEntry created = new FullTraceBufferEntry(traceId, profile, openedAtMs);
        FullTraceBufferEntry raced = entries.putIfAbsent(traceId, created);
        return Optional.of(raced != null ? raced : created);
    }

    public Optional<FullTraceBufferEntry> get(String traceId) {
        return Optional.ofNullable(entries.get(traceId));
    }

    public void markLost(String traceId) {
        FullTraceBufferEntry e = entries.get(traceId);
        if (e != null) {
            e.markLost();
        }
    }

    public void remove(String traceId) {
        entries.remove(traceId);
    }

    public int size() {
        return entries.size();
    }

    public int maxEntries() {
        return maxEntries;
    }
}
