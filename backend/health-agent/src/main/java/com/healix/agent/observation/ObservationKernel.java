package com.healix.agent.observation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * 批次 1 的内存内核：三个有界队列、暂存、状态表、拒绝结构、过期标记和两道独立闸门。
 * 不注册 Spring Bean，不连接数据库，不注册 Micrometer。
 *
 * <p>请求侧只用 {@code offer}，等待时间为 0。{@link #tick()} 模拟单线程写入者的一轮。
 * 状态、拒绝集合、待拒绝列表、过期标记都只按 300 秒到期删除，不提前淘汰仍在窗口内的条目。
 */
public final class ObservationKernel {

    private final ObservationClock clock;
    private final CoreTxnHandler txnHandler;
    private final DetailSink detailSink;
    private final ObservationCounters counters = new ObservationCounters();

    private final ArrayBlockingQueue<String> coreQueue =
            new ArrayBlockingQueue<>(ObservationLimits.CORE_QUEUE_CAPACITY);
    private final ArrayBlockingQueue<Detail> sampleQueue =
            new ArrayBlockingQueue<>(ObservationLimits.SAMPLE_QUEUE_CAPACITY);
    private final ArrayBlockingQueue<Detail> keepQueue =
            new ArrayBlockingQueue<>(ObservationLimits.KEEP_QUEUE_CAPACITY);

    private final LinkedHashMap<String, TraceState> states = new LinkedHashMap<>();
    private final LinkedHashMap<String, Long> rejectionSet = new LinkedHashMap<>();
    private final LinkedHashMap<String, Long> pendingRejection = new LinkedHashMap<>();
    private final LinkedHashMap<String, Long> expiryMarks = new LinkedHashMap<>();
    private final LinkedHashMap<String, ArrayDeque<String>> staging = new LinkedHashMap<>();

    private int stagedCount;
    private boolean closed;

    /** 只在两个拒绝结构都写不进时置位。 */
    private boolean rejectionGate;
    private Long rejectionObservationStartedAt;

    /** 只在状态到期写不进过期标记时置位。 */
    private boolean expiryGate;
    private Long expiryObservationStartedAt;

    public ObservationKernel(ObservationClock clock, CoreTxnHandler txnHandler, DetailSink detailSink) {
        this.clock = clock;
        this.txnHandler = txnHandler;
        this.detailSink = detailSink;
    }

    public ObservationCounters counters() {
        return counters;
    }

    public int coreQueueDepth() {
        return coreQueue.size();
    }

    public int sampleQueueDepth() {
        return sampleQueue.size();
    }

    public int keepQueueDepth() {
        return keepQueue.size();
    }

    public int stateCount() {
        return states.size();
    }

    public int stagingCount() {
        return stagedCount;
    }

    public int rejectionCount() {
        return rejectionSet.size();
    }

    public int pendingRejectionCount() {
        return pendingRejection.size();
    }

    public int expiryMarkCount() {
        return expiryMarks.size();
    }

    public boolean rejectionGate() {
        return rejectionGate;
    }

    public boolean expiryGate() {
        return expiryGate;
    }

    public boolean rejectionObservationActive() {
        return rejectionObservationStartedAt != null;
    }

    public boolean expiryObservationActive() {
        return expiryObservationStartedAt != null;
    }

    public Optional<TracePhase> phase(String traceId) {
        TraceState state = states.get(traceId);
        return state == null ? Optional.empty() : Optional.of(state.phase);
    }

    public boolean rejected(String traceId) {
        return rejectionSet.containsKey(traceId) || pendingRejection.containsKey(traceId);
    }

    public boolean expiryMarked(String traceId) {
        return expiryMarks.containsKey(traceId);
    }

    public synchronized QueueOfferResult offerCore(String traceId) {
        requireId(traceId);
        if (closed) {
            return QueueOfferResult.shutdown(QueueKind.CORE);
        }
        if (!coreQueue.offer(traceId)) {
            counters.addQueueFull(QueueKind.CORE);
            markDropped(traceId);
            return QueueOfferResult.full(QueueKind.CORE);
        }
        return QueueOfferResult.accepted(QueueKind.CORE);
    }

    public synchronized QueueOfferResult offerSuccessDetail(
            String traceId, String detailId, DetailSampleStrategy strategy) {
        requireId(traceId);
        requireId(detailId);
        if (strategy == null) {
            throw new IllegalArgumentException("sample strategy is required");
        }
        if (!strategy.sampleSuccessDetail(traceId)) {
            return QueueOfferResult.notSampled();
        }
        return offerDetail(QueueKind.DETAIL_SAMPLE, sampleQueue, traceId, detailId);
    }

    public synchronized QueueOfferResult offerKeepDetail(String traceId, String detailId) {
        requireId(traceId);
        requireId(detailId);
        return offerDetail(QueueKind.DETAIL_KEEP, keepQueue, traceId, detailId);
    }

    public synchronized void tick() {
        if (closed) {
            return;
        }
        expireDue();
        promotePending();
        maybeStartObservations();
        drainCore();
        drainDetails(keepQueue);
        drainDetails(sampleQueue);
        maybeLiftObservations();
    }

    public synchronized void shutdown() {
        if (closed) {
            return;
        }
        closed = true;
        List<String> traceIds = new ArrayList<>(staging.keySet());
        for (String traceId : traceIds) {
            discardStaged(traceId, DiscardReason.SHUTDOWN);
        }
        abandonQueued(sampleQueue, DiscardReason.SHUTDOWN);
        abandonQueued(keepQueue, DiscardReason.SHUTDOWN);
    }

    private void abandonQueued(ArrayBlockingQueue<Detail> queue, DiscardReason reason) {
        Detail detail;
        while ((detail = queue.poll()) != null) {
            counters.add(reason);
            detailSink.abandon(detail.detailId);
        }
    }

    private QueueOfferResult offerDetail(
            QueueKind kind, ArrayBlockingQueue<Detail> queue, String traceId, String detailId) {
        if (closed) {
            return QueueOfferResult.shutdown(kind);
        }
        if (!queue.offer(new Detail(traceId, detailId))) {
            counters.addQueueFull(kind);
            return QueueOfferResult.full(kind);
        }
        return QueueOfferResult.accepted(kind);
    }

    private void markDropped(String traceId) {
        TraceState existing = states.get(traceId);
        if (existing != null) {
            existing.phase = TracePhase.DROPPED;
            existing.deadlineAt = now() + ObservationLimits.WINDOW_MILLIS;
            discardStaged(traceId, DiscardReason.CORE_DROPPED);
            return;
        }
        if (blockedFromNewState(traceId)) {
            return;
        }
        states.put(traceId, new TraceState(TracePhase.DROPPED, now() + ObservationLimits.WINDOW_MILLIS));
        discardStaged(traceId, DiscardReason.CORE_DROPPED);
    }

    private void drainCore() {
        String traceId;
        while ((traceId = coreQueue.poll()) != null) {
            CoreTxnOutcome outcome = txnHandler.apply(traceId);
            switch (outcome) {
                case COMMITTED_NEW, ALREADY_COMMITTED -> onCommitted(traceId);
                case FAILED -> onFailed(traceId);
            }
        }
    }

    private void onCommitted(String traceId) {
        TraceState existing = states.get(traceId);
        if (existing != null) {
            if (existing.phase != TracePhase.COMMITTED) {
                existing.phase = TracePhase.COMMITTED;
                existing.deadlineAt = now() + ObservationLimits.WINDOW_MILLIS;
            }
            flushCommitted(traceId);
            return;
        }
        if (expiryMarks.containsKey(traceId)) {
            discardStaged(traceId, DiscardReason.LATE_AFTER_WINDOW);
            return;
        }
        if (rejected(traceId) || blockedFromNewState(traceId)) {
            if (!rejected(traceId)) {
                rememberRejectionOrTripGate(traceId);
            }
            discardStaged(traceId, DiscardReason.STATE_MAP_FULL);
            return;
        }
        states.put(traceId, new TraceState(TracePhase.COMMITTED, now() + ObservationLimits.WINDOW_MILLIS));
        flushCommitted(traceId);
    }

    private void onFailed(String traceId) {
        TraceState existing = states.get(traceId);
        if (existing != null) {
            existing.phase = TracePhase.FAILED;
            existing.deadlineAt = now() + ObservationLimits.WINDOW_MILLIS;
            discardStaged(traceId, DiscardReason.CORE_TXN_FAILED);
            return;
        }
        discardStaged(traceId, DiscardReason.CORE_TXN_FAILED);
        if (!expiryMarks.containsKey(traceId) && !blockedFromNewState(traceId)) {
            states.put(traceId, new TraceState(TracePhase.FAILED, now() + ObservationLimits.WINDOW_MILLIS));
            return;
        }
        if (!expiryMarks.containsKey(traceId) && !rejected(traceId)) {
            rememberRejectionOrTripGate(traceId);
        }
    }

    private void drainDetails(ArrayBlockingQueue<Detail> queue) {
        Detail detail;
        while ((detail = queue.poll()) != null) {
            acceptDetail(detail);
        }
    }

    private void acceptDetail(Detail detail) {
        String traceId = detail.traceId;
        TraceState state = states.get(traceId);
        if (state != null) {
            switch (state.phase) {
                case DROPPED -> {
                    discardStaged(traceId, DiscardReason.CORE_DROPPED);
                    rejectCurrent(detail, DiscardReason.CORE_DROPPED);
                }
                case FAILED -> {
                    discardStaged(traceId, DiscardReason.CORE_TXN_FAILED);
                    rejectCurrent(detail, DiscardReason.CORE_TXN_FAILED);
                }
                case COMMITTED -> detailSink.insert(traceId, detail.detailId);
                case UNRESOLVED -> stageOrOverflow(traceId, detail.detailId);
            }
            return;
        }
        if (expiryMarks.containsKey(traceId)) {
            discardStaged(traceId, DiscardReason.LATE_AFTER_WINDOW);
            rejectCurrent(detail, DiscardReason.LATE_AFTER_WINDOW);
            return;
        }
        if (rejected(traceId)) {
            discardStaged(traceId, DiscardReason.STATE_MAP_FULL);
            rejectCurrent(detail, DiscardReason.STATE_MAP_FULL);
            return;
        }
        if (rejectionGate || expiryGate || expiryMarksFull() || statesFull()) {
            refuseStateless(traceId);
            rejectCurrent(detail, DiscardReason.STATE_MAP_FULL);
            return;
        }
        stageOrOverflow(traceId, detail.detailId);
    }

    private void rejectCurrent(Detail detail, DiscardReason reason) {
        counters.add(reason);
        detailSink.abandon(detail.detailId);
    }

    /**
     * 无状态且不能走第 3 条。当前这条由调用方计数；已经在暂存里的同 Trace 明细在这里按同一原因清掉。
     */
    private void refuseStateless(String traceId) {
        boolean shouldRecord = statesFull() || observationRecording();
        if (shouldRecord) {
            rememberRejectionOrTripGate(traceId);
        }
        discardStaged(traceId, DiscardReason.STATE_MAP_FULL);
    }

    private boolean observationRecording() {
        return (rejectionGate && rejectionObservationStartedAt != null)
                || (expiryGate && expiryObservationStartedAt != null);
    }

    private void stageOrOverflow(String traceId, String detailId) {
        if (stagedCount >= ObservationLimits.STAGING_CAPACITY) {
            counters.add(DiscardReason.STAGING_OVERFLOW);
            detailSink.abandon(detailId);
            return;
        }
        staging.computeIfAbsent(traceId, ignored -> new ArrayDeque<>()).add(detailId);
        stagedCount++;
        if (!states.containsKey(traceId)) {
            states.put(traceId, new TraceState(TracePhase.UNRESOLVED, now() + ObservationLimits.WINDOW_MILLIS));
        }
    }

    private void flushCommitted(String traceId) {
        ArrayDeque<String> details = staging.remove(traceId);
        if (details == null) {
            return;
        }
        stagedCount -= details.size();
        for (String detailId : details) {
            detailSink.insert(traceId, detailId);
        }
    }

    private void discardStaged(String traceId, DiscardReason reason) {
        ArrayDeque<String> details = staging.remove(traceId);
        if (details == null) {
            return;
        }
        stagedCount -= details.size();
        for (String detailId : details) {
            counters.add(reason);
            detailSink.abandon(detailId);
        }
    }

    private void expireDue() {
        expireStates();
        expireIds(rejectionSet);
        expireIds(pendingRejection);
        expireIds(expiryMarks);
    }

    private void expireStates() {
        long now = now();
        List<String> due = new ArrayList<>();
        for (Map.Entry<String, TraceState> entry : states.entrySet()) {
            if (now >= entry.getValue().deadlineAt) {
                due.add(entry.getKey());
            }
        }
        for (String traceId : due) {
            TraceState state = states.remove(traceId);
            DiscardReason reason = switch (state.phase) {
                case UNRESOLVED -> DiscardReason.HEADER_WAIT_TIMEOUT;
                case DROPPED -> DiscardReason.CORE_DROPPED;
                case FAILED -> DiscardReason.CORE_TXN_FAILED;
                case COMMITTED -> DiscardReason.LATE_AFTER_WINDOW;
            };
            discardStaged(traceId, reason);
            writeExpiryMark(traceId);
        }
    }

    private void writeExpiryMark(String traceId) {
        long deadline = now() + ObservationLimits.WINDOW_MILLIS;
        if (expiryMarks.containsKey(traceId)) {
            expiryMarks.put(traceId, deadline);
            return;
        }
        if (!expiryMarksFull()) {
            expiryMarks.put(traceId, deadline);
            return;
        }
        expiryGate = true;
        expiryObservationStartedAt = null;
    }

    private void expireIds(LinkedHashMap<String, Long> ids) {
        long now = now();
        List<String> due = new ArrayList<>();
        for (Map.Entry<String, Long> entry : ids.entrySet()) {
            if (now >= entry.getValue()) {
                due.add(entry.getKey());
            }
        }
        for (String traceId : due) {
            ids.remove(traceId);
        }
    }

    private void promotePending() {
        var iterator = pendingRejection.entrySet().iterator();
        while (iterator.hasNext() && rejectionSet.size() < ObservationLimits.REJECTION_CAPACITY) {
            Map.Entry<String, Long> entry = iterator.next();
            iterator.remove();
            if (!rejectionSet.containsKey(entry.getKey())) {
                rejectionSet.put(entry.getKey(), entry.getValue());
            }
        }
    }

    private void maybeStartObservations() {
        if (rejectionGate && rejectionObservationStartedAt == null && pendingHasSpace()) {
            rejectionObservationStartedAt = now();
        }
        if (expiryGate && expiryObservationStartedAt == null && !expiryMarksFull()) {
            expiryObservationStartedAt = now();
        }
    }

    private void maybeLiftObservations() {
        long now = now();
        if (rejectionGate && rejectionObservationStartedAt != null
                && now >= rejectionObservationStartedAt + ObservationLimits.WINDOW_MILLIS) {
            if (canWriteRejection()) {
                rejectionGate = false;
                rejectionObservationStartedAt = null;
            } else {
                rejectionObservationStartedAt = null;
            }
        }
        if (expiryGate && expiryObservationStartedAt != null
                && now >= expiryObservationStartedAt + ObservationLimits.WINDOW_MILLIS) {
            if (!expiryMarksFull() && canWriteRejection()) {
                expiryGate = false;
                expiryObservationStartedAt = null;
            } else {
                expiryObservationStartedAt = null;
            }
        }
    }

    private void rememberRejectionOrTripGate(String traceId) {
        if (rememberRejection(traceId)) {
            return;
        }
        rejectionGate = true;
        rejectionObservationStartedAt = null;
        if (expiryObservationStartedAt != null) {
            expiryObservationStartedAt = null;
        }
    }

    private boolean rememberRejection(String traceId) {
        if (rejected(traceId)) {
            return true;
        }
        long deadline = now() + ObservationLimits.WINDOW_MILLIS;
        if (rejectionSet.size() < ObservationLimits.REJECTION_CAPACITY) {
            rejectionSet.put(traceId, deadline);
            return true;
        }
        if (pendingRejection.size() < ObservationLimits.PENDING_REJECTION_CAPACITY) {
            pendingRejection.put(traceId, deadline);
            return true;
        }
        return false;
    }

    private boolean blockedFromNewState(String traceId) {
        return rejectionGate
                || expiryGate
                || statesFull()
                || expiryMarksFull()
                || rejected(traceId)
                || expiryMarks.containsKey(traceId);
    }

    private boolean statesFull() {
        return states.size() >= ObservationLimits.STATE_CAPACITY;
    }

    private boolean expiryMarksFull() {
        return expiryMarks.size() >= ObservationLimits.EXPIRY_MARK_CAPACITY;
    }

    private boolean pendingHasSpace() {
        return pendingRejection.size() < ObservationLimits.PENDING_REJECTION_CAPACITY;
    }

    private boolean canWriteRejection() {
        return rejectionSet.size() < ObservationLimits.REJECTION_CAPACITY || pendingHasSpace();
    }

    private long now() {
        return clock.epochMilli();
    }

    private static void requireId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id is required");
        }
    }

    private static final class Detail {
        private final String traceId;
        private final String detailId;

        private Detail(String traceId, String detailId) {
            this.traceId = traceId;
            this.detailId = detailId;
        }
    }

    private static final class TraceState {
        private TracePhase phase;
        private long deadlineAt;

        private TraceState(TracePhase phase, long deadlineAt) {
            this.phase = phase;
            this.deadlineAt = deadlineAt;
        }
    }
}
