package com.healix.obs.fulltrace;

import com.healix.agent.observation.QueueOfferResult;
import com.healix.agent.observation.QueueOfferStatus;
import com.healix.agent.observation.fulltrace.CompletenessLedger;
import com.healix.agent.observation.fulltrace.CompletenessReasonCode;
import com.healix.agent.observation.fulltrace.CompletenessStatus;
import com.healix.agent.observation.fulltrace.EvidenceOutcome;
import com.healix.agent.observation.fulltrace.LedgerEventKind;
import com.healix.agent.observation.fulltrace.LedgerRegisterOutcome;
import com.healix.agent.observation.fulltrace.TraceCompletenessView;
import com.healix.obs.collection.CollectionProfile;
import com.healix.obs.detail.DetailEvidenceListener;
import com.healix.obs.detail.DetailWriteResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Full Trace 生产接线中枢：Ledger + Bridge Buffer + Orphan + L1 Gate → L2 publishedStatus。
 *
 * <p>观测异常一律吞掉。ACCEPTED ≠ WRITTEN；L0 ≠ L2；不得挂错 Trace。
 */
public final class FullTraceBridge implements DetailEvidenceListener {

    private static final Logger log = LoggerFactory.getLogger(FullTraceBridge.class);

    public static final int DEFAULT_BUFFER_CAPACITY = 4096;
    public static final int DEFAULT_LEDGER_CAPACITY = 4096;

    private final CompletenessLedger ledger;
    private final FullTraceBuffer buffer;
    private final OrphanAggregate orphans;
    private final int ledgerCapacity;

    public FullTraceBridge() {
        this(
                new CompletenessLedger(),
                new FullTraceBuffer(DEFAULT_BUFFER_CAPACITY),
                new OrphanAggregate(),
                DEFAULT_LEDGER_CAPACITY);
    }

    public FullTraceBridge(
            CompletenessLedger ledger,
            FullTraceBuffer buffer,
            OrphanAggregate orphans,
            int ledgerCapacity) {
        this.ledger = Objects.requireNonNull(ledger);
        this.buffer = Objects.requireNonNull(buffer);
        this.orphans = Objects.requireNonNull(orphans);
        this.ledgerCapacity = ledgerCapacity;
    }

    public CompletenessLedger ledger() {
        return ledger;
    }

    public FullTraceBuffer buffer() {
        return buffer;
    }

    public OrphanAggregate orphans() {
        return orphans;
    }

    public void onTraceOpened(String traceId, CollectionProfile profile, long openedAtMs) {
        if (traceId == null || profile == null) {
            orphans.recordUnattributableOffer();
            return;
        }
        try {
            if (buffer.size() >= ledgerCapacity && buffer.get(traceId).isEmpty()) {
                orphans.recordLedgerOpenRejected();
                return;
            }
            ledger.open(traceId);
            Optional<FullTraceBufferEntry> entry = buffer.open(traceId, profile, openedAtMs);
            if (entry.isEmpty()) {
                orphans.recordLedgerOpenRejected();
                safe(() -> ledger.markLedgerLost(traceId));
            }
        } catch (RuntimeException ex) {
            log.debug("fulltrace open failed traceId={}", traceId, ex);
            orphans.recordUnattributableOffer();
        }
    }

    public void onTraceClosed(String traceId, String closeReason) {
        if (traceId == null) {
            orphans.recordUnattributableOffer();
            return;
        }
        try {
            buffer.get(traceId).ifPresent(e -> e.markClosed(closeReason));
            if (!ledger.isOpen(traceId)) {
                orphans.recordBufferLostSignal();
                return;
            }
            ledger.markHeaderCommitted(traceId);
        } catch (RuntimeException ex) {
            log.debug("fulltrace close failed traceId={}", traceId, ex);
        }
    }

    /**
     * IMPL-3：保留真实 QueueOfferResult。ACCEPTED ≠ WRITTEN。
     *
     * @param successDetailPath 成功 Model/Tool sample 路径
     */
    public void onDetailOffer(
            String traceId,
            String detailId,
            CollectionProfile profile,
            QueueOfferResult result,
            boolean successDetailPath) {
        if (result == null) {
            orphans.recordUnattributableOffer();
            return;
        }
        if (traceId == null || detailId == null) {
            orphans.recordUnattributableOffer();
            return;
        }
        try {
            FullTraceBufferEntry entry = buffer.get(traceId).orElse(null);
            if (entry == null || entry.lost()) {
                orphans.recordQueueDropOrphan("buffer_missing");
                return;
            }
            CollectionProfile pinned = profile != null ? profile : entry.collectionProfile();
            boolean expectDetail = shouldExpectDetail(pinned, successDetailPath, result.status());
            if (expectDetail) {
                if (!tryExpectDetail(traceId, detailId)) {
                    orphans.recordLedgerRegisterRejected();
                }
            }
            switch (result.status()) {
                case ACCEPTED -> {
                    // 等待 Writer Evidence
                }
                case NOT_SAMPLED -> {
                    // D16：非成功 Evidence；OFF 通常无 Expect
                }
                case REJECTED_FULL -> attributeDrop(traceId, detailId, "QUEUE_FULL");
                case REJECTED_SHUTDOWN -> {
                    safe(() -> ledger.addReason(traceId, CompletenessReasonCode.SHUTDOWN_DISCARD));
                    safe(() -> ledger.seal(traceId));
                }
            }
        } catch (RuntimeException ex) {
            log.debug("fulltrace offer handle failed traceId={} detailId={}", traceId, detailId, ex);
            orphans.recordUnattributableOffer();
        }
    }

    @Override
    public void onDetailWriteResults(List<DetailWriteResult> results) {
        if (results == null || results.isEmpty()) {
            return;
        }
        for (DetailWriteResult r : results) {
            try {
                if (r.traceId() == null || r.detailId() == null) {
                    orphans.recordUnattributableOffer();
                    continue;
                }
                if (!ledger.isOpen(r.traceId()) || buffer.get(r.traceId()).isEmpty()) {
                    orphans.recordLedgerRegisterRejected();
                    continue;
                }
                ledger.markDetailResult(r.traceId(), r.detailId(), r.outcome());
            } catch (RuntimeException ex) {
                log.debug("fulltrace evidence failed detailId={}", r.detailId(), ex);
                orphans.recordLedgerRegisterRejected();
            }
        }
    }

    /** L1 Gate → L2 publishedStatus（3-B.8）。 */
    public PublishedCompleteness publish(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            return new PublishedCompleteness(
                    "unknown",
                    CompletenessStatus.UNKNOWN,
                    CompletenessStatus.UNKNOWN,
                    "MISSING_TRACE_ID",
                    null,
                    Set.of("MISSING_TRACE_ID"));
        }
        FullTraceBufferEntry entry = buffer.get(traceId).orElse(null);
        if (entry == null || entry.lost()) {
            orphans.recordBufferLostSignal();
            return new PublishedCompleteness(
                    traceId,
                    CompletenessStatus.UNKNOWN,
                    CompletenessStatus.UNKNOWN,
                    "BUFFER_LOST",
                    entry == null ? null : entry.collectionProfile(),
                    Set.of("BUFFER_LOST"));
        }
        TraceCompletenessView l0 = ledger.query(traceId);
        CompletenessStatus raw = l0.status();
        Set<String> reasons = new HashSet<>();
        l0.reasons().forEach(r -> reasons.add(r.name()));
        if (l0.ledgerLost() || !l0.present()) {
            reasons.add(CompletenessReasonCode.LEDGER_LOST.name());
            return new PublishedCompleteness(
                    traceId,
                    CompletenessStatus.UNKNOWN,
                    CompletenessStatus.UNKNOWN,
                    "LEDGER_LOST",
                    entry.collectionProfile(),
                    reasons);
        }

        CollectionProfile profile = entry.collectionProfile();
        if (!profile.successDetailCollectionCapable()) {
            reasons.add("PROFILE_NO_SUCCESS_DETAIL_CAPABILITY");
            return new PublishedCompleteness(
                    traceId,
                    CompletenessStatus.PARTIAL,
                    raw,
                    "PROFILE_OFF_OR_NO_CAPABILITY",
                    profile,
                    reasons);
        }

        TraceCompletenessView reconciled = ledger.reconcile(traceId);
        raw = reconciled.status();
        reasons.clear();
        reconciled.reasons().forEach(r -> reasons.add(r.name()));

        if (hasBlockingReasons(reconciled) || raw != CompletenessStatus.COMPLETE) {
            CompletenessStatus pub =
                    raw == CompletenessStatus.UNKNOWN
                            ? CompletenessStatus.UNKNOWN
                            : CompletenessStatus.PARTIAL;
            return new PublishedCompleteness(
                    traceId, pub, raw, "L0_NOT_COMPLETE_OR_BLOCKED", profile, reasons);
        }
        return new PublishedCompleteness(
                traceId, CompletenessStatus.COMPLETE, raw, "GATE_PASS", profile, reasons);
    }

    public EvidenceReconcileReport reconcileEvidence(String traceId) {
        PublishedCompleteness pub = publish(traceId);
        TraceCompletenessView l0 = ledger.query(traceId);
        return new EvidenceReconcileReport(traceId, l0, pub, orphans.total());
    }

    public void markBufferLost(String traceId) {
        buffer.markLost(traceId);
        safe(() -> {
            if (ledger.isOpen(traceId)) {
                ledger.markContextLost(traceId);
                ledger.seal(traceId);
            }
        });
    }

    public void markLedgerLost(String traceId) {
        safe(() -> ledger.markLedgerLost(traceId));
        buffer.markLost(traceId);
    }

    private void attributeDrop(String traceId, String detailId, String reason) {
        try {
            if (!ledger.isOpen(traceId)) {
                orphans.recordQueueDropOrphan(reason);
                return;
            }
            ledger.markQueueDropped(traceId, detailId);
        } catch (RuntimeException ex) {
            orphans.recordQueueDropOrphan(reason);
        }
    }

    private boolean tryExpectDetail(String traceId, String detailId) {
        try {
            LedgerRegisterOutcome out = ledger.expect(traceId, LedgerEventKind.DETAIL, detailId);
            return out == LedgerRegisterOutcome.ACCEPTED || out == LedgerRegisterOutcome.DUPLICATE;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean shouldExpectDetail(
            CollectionProfile profile, boolean successDetailPath, QueueOfferStatus status) {
        if (!successDetailPath) {
            return status == QueueOfferStatus.ACCEPTED
                    || status == QueueOfferStatus.REJECTED_FULL
                    || status == QueueOfferStatus.REJECTED_SHUTDOWN;
        }
        return profile.successDetailCollectionCapable();
    }

    private static boolean hasBlockingReasons(TraceCompletenessView view) {
        EnumSet<CompletenessReasonCode> blocking = EnumSet.of(
                CompletenessReasonCode.QUEUE_DROPPED,
                CompletenessReasonCode.WRITE_FAILED,
                CompletenessReasonCode.WRITE_UNCERTAIN,
                CompletenessReasonCode.SHUTDOWN_DISCARD,
                CompletenessReasonCode.LEDGER_LOST,
                CompletenessReasonCode.CONTEXT_LOST,
                CompletenessReasonCode.MISSING_DETAIL,
                CompletenessReasonCode.DETAILS_PENDING,
                CompletenessReasonCode.SPAN_NOT_CLOSED,
                CompletenessReasonCode.CORE_FAILED);
        for (CompletenessReasonCode r : view.reasons()) {
            if (blocking.contains(r)) {
                return true;
            }
        }
        return false;
    }

    private static void safe(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException ignored) {
            // swallow
        }
    }
}
