package com.healix.obs.detail;

import com.healix.agent.observation.DetailSink;
import com.healix.agent.observation.ObservationClock;
import com.healix.obs.ObsWriteCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 批次 1 {@link DetailSink} 实现：只在内核判定 COMMITTED 后入缓冲；
 * 按 200 条或 200ms 刷库。关闭观测或 shutdown 时不写库。
 * 时间来自 {@link ObservationClock}，测试可推进，不用真实 sleep。
 */
public final class BatchingDetailSink implements DetailSink {

    private static final Logger log = LoggerFactory.getLogger(BatchingDetailSink.class);

    public static final int BATCH_SIZE = 200;
    public static final long BATCH_WAIT_MILLIS = 200L;

    private final ObservationClock clock;
    private final ObsDetailRegistry registry;
    private final ObsDetailBatchWriter writer;
    private final ObsWriteCounters counters;
    private final boolean enabled;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private volatile DetailEvidenceListener evidenceListener = DetailEvidenceListener.NOOP;

    private final List<ObsDetailPayload> buffer = new ArrayList<>();
    private Long bufferOpenedAtMillis;

    public BatchingDetailSink(
            ObservationClock clock,
            ObsDetailRegistry registry,
            ObsDetailBatchWriter writer,
            ObsWriteCounters counters,
            boolean enabled) {
        this.clock = Objects.requireNonNull(clock);
        this.registry = Objects.requireNonNull(registry);
        this.writer = Objects.requireNonNull(writer);
        this.counters = Objects.requireNonNull(counters);
        this.enabled = enabled;
    }

    /** C2：挂接逐条写结果监听（如 FullTraceBridge）。 */
    public void setEvidenceListener(DetailEvidenceListener listener) {
        this.evidenceListener = listener == null ? DetailEvidenceListener.NOOP : listener;
    }

    @Override
    public void insert(String traceId, String detailId) {
        if (!enabled || closed.get()) {
            // ACCEPTED 后禁止 clear；用 abandon 释放且不记 WRITTEN / 非 WRITE_UNCERTAIN
            registry.abandon(detailId);
            return;
        }
        try {
            ObsDetailPayload payload = registry.take(detailId).orElse(null);
            if (payload == null) {
                // clear/abandon 竞争：不得伪造 WRITTEN（亦非 WRITE_UNCERTAIN）
                log.warn("obs detail missing payload traceId={} detailId={}", traceId, detailId);
                counters.incrementWriteFail();
                return;
            }
            if (!Objects.equals(payload.traceId(), traceId)) {
                log.warn("obs detail trace mismatch expected={} actual={}", traceId, payload.traceId());
                counters.incrementWriteFail();
                return;
            }
            synchronized (buffer) {
                if (bufferOpenedAtMillis == null) {
                    bufferOpenedAtMillis = clock.epochMilli();
                }
                buffer.add(payload);
            }
        } catch (RuntimeException ex) {
            counters.incrementWriteFail();
            log.warn("obs detail buffer failed traceId={} detailId={}", traceId, detailId, ex);
        }
    }

    @Override
    public void abandon(String detailId) {
        registry.abandon(detailId);
    }

    /**
     * 由编排器在 {@code kernel.tick()} 之后调用。使用可控时钟毫秒，便于单测 200ms 触发。
     */
    public void flushDue(long nowEpochMilli) {
        if (!enabled || closed.get()) {
            return;
        }
        List<ObsDetailPayload> toWrite = null;
        synchronized (buffer) {
            if (buffer.isEmpty()) {
                return;
            }
            boolean sizeHit = buffer.size() >= BATCH_SIZE;
            boolean timeHit = bufferOpenedAtMillis != null
                    && nowEpochMilli - bufferOpenedAtMillis >= BATCH_WAIT_MILLIS;
            if (!sizeHit && !timeHit) {
                return;
            }
            toWrite = new ArrayList<>(buffer);
            buffer.clear();
            bufferOpenedAtMillis = null;
        }
        dispatchWrite(toWrite);
    }

    /** 测试或显式刷出。 */
    public void flushNow() {
        if (!enabled || closed.get()) {
            return;
        }
        List<ObsDetailPayload> toWrite;
        synchronized (buffer) {
            if (buffer.isEmpty()) {
                return;
            }
            toWrite = new ArrayList<>(buffer);
            buffer.clear();
            bufferOpenedAtMillis = null;
        }
        dispatchWrite(toWrite);
    }

    private void dispatchWrite(List<ObsDetailPayload> toWrite) {
        List<DetailWriteResult> results = writer.writeAllDetailed(toWrite);
        try {
            evidenceListener.onDetailWriteResults(results);
        } catch (RuntimeException ex) {
            log.debug("obs detail evidence listener failed", ex);
        }
    }

    /** v0.2.2：退出丢弃未持久化缓冲，不 flush、不补头。 */
    public void shutdown() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        int discarded;
        synchronized (buffer) {
            discarded = buffer.size();
            buffer.clear();
            bufferOpenedAtMillis = null;
        }
        if (discarded > 0) {
            counters.addDetailShutdownDiscarded(discarded);
        }
    }

    public int bufferedCount() {
        synchronized (buffer) {
            return buffer.size();
        }
    }

    public boolean isClosed() {
        return closed.get();
    }
}
