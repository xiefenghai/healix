package com.healix.agent.observation.fulltrace;

import java.util.EnumSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 进程内 Completeness Ledger：Expect ↔ Evidence 幂等账本与完整性判定。
 *
 * <p>纯内存、无 Spring/DB/中间件依赖。不修改业务终态，不接 Sidecar。
 * 线程安全；不通过 ThreadLocal 跨线程传递证据。
 */
public final class CompletenessLedger {

    private final ConcurrentMap<String, TraceAccount> accounts = new ConcurrentHashMap<>();

    /** 初始化 Trace 账本；已存在则幂等。 */
    public void open(String traceId) {
        String id = requireTraceId(traceId);
        accounts.computeIfAbsent(id, TraceAccount::new);
    }

    public boolean isOpen(String traceId) {
        TraceAccount a = accounts.get(requireTraceId(traceId));
        return a != null && !a.ledgerLost;
    }

    public LedgerRegisterOutcome expect(String traceId, LedgerEventKind kind, String eventId) {
        TraceAccount account = requireAccount(traceId);
        return account.expect(kind, eventId);
    }

    public LedgerRegisterOutcome evidence(
            String traceId, LedgerEventKind kind, String eventId, EvidenceOutcome outcome) {
        return evidence(traceId, kind, eventId, outcome, null);
    }

    public LedgerRegisterOutcome evidence(
            String traceId,
            LedgerEventKind kind,
            String eventId,
            EvidenceOutcome outcome,
            String note) {
        TraceAccount account = requireAccount(traceId);
        return account.evidence(kind, eventId, outcome, note);
    }

    /** 登记不完整原因（幂等；UNKNOWN 类原因会使账本不可升 COMPLETE）。 */
    public LedgerRegisterOutcome addReason(String traceId, CompletenessReasonCode reason) {
        TraceAccount account = requireAccount(traceId);
        return account.addStickyReason(reason);
    }

    /**
     * Header COMMITTED：若明细尚未完成，标记 {@link CompletenessReasonCode#DETAILS_PENDING}，
     * 不得据此 COMPLETE。
     */
    public void markHeaderCommitted(String traceId) {
        TraceAccount account = requireAccount(traceId);
        account.markHeaderCommitted();
    }

    /** 显式标记明细仍待完成（通常由 {@link #markHeaderCommitted} 触发）。 */
    public void markDetailsPending(String traceId) {
        TraceAccount account = requireAccount(traceId);
        account.markDetailsPending();
    }

    /**
     * 登记明细完成结果。成功可清除 DETAILS_PENDING；失败/不确定写入对应原因。
     *
     * @param detailId 明细幂等 id；可与 expect(DETAIL, detailId) 对齐
     */
    public LedgerRegisterOutcome markDetailResult(
            String traceId, String detailId, EvidenceOutcome outcome) {
        TraceAccount account = requireAccount(traceId);
        return account.markDetailResult(detailId, outcome);
    }

    /** 登记 Span 需要闭合（Expect SPAN）。 */
    public LedgerRegisterOutcome expectSpanClose(String traceId, String spanId) {
        return expect(traceId, LedgerEventKind.SPAN, spanId);
    }

    /** 登记 Span 已闭合证据。 */
    public LedgerRegisterOutcome markSpanClosed(
            String traceId, String spanId, EvidenceOutcome outcome) {
        return evidence(traceId, LedgerEventKind.SPAN, spanId, outcome, null);
    }

    /** 队列丢弃：PARTIAL + QUEUE_DROPPED，并封印不得升 COMPLETE。 */
    public LedgerRegisterOutcome markQueueDropped(String traceId, String dropId) {
        TraceAccount account = requireAccount(traceId);
        return account.markQueueDropped(dropId);
    }

    /** 上下文丢失：UNKNOWN + CONTEXT_LOST。 */
    public LedgerRegisterOutcome markContextLost(String traceId) {
        return addReason(traceId, CompletenessReasonCode.CONTEXT_LOST);
    }

    /**
     * 标记账本丢失/不可恢复：强制 UNKNOWN + LEDGER_LOST。
     * 不得用剩余内存对象假装可恢复完整证据链。
     */
    public void markLedgerLost(String traceId) {
        String id = requireTraceId(traceId);
        TraceAccount account = accounts.computeIfAbsent(id, TraceAccount::new);
        account.markLedgerLost();
    }

    /**
     * 封印：之后即使迟到成功证据，也不得将已终结 PARTIAL/UNKNOWN 升为 COMPLETE。
     * 符合 ADR「迟到证据不得随意升级」。
     */
    public void seal(String traceId) {
        requireAccount(traceId).seal();
    }

    public TraceCompletenessView query(String traceId) {
        String id = requireTraceId(traceId);
        TraceAccount account = accounts.get(id);
        if (account == null) {
            return TraceCompletenessView.lost(id);
        }
        return account.snapshot(false);
    }

    /** 确定性 reconcile；重复调用在相同事实下结果稳定。 */
    public TraceCompletenessView reconcile(String traceId) {
        String id = requireTraceId(traceId);
        TraceAccount account = accounts.get(id);
        if (account == null) {
            return TraceCompletenessView.lost(id);
        }
        return account.reconcile();
    }

    private TraceAccount requireAccount(String traceId) {
        String id = requireTraceId(traceId);
        TraceAccount account = accounts.get(id);
        if (account == null || account.ledgerLost) {
            throw new IllegalStateException(
                    account == null
                            ? "no ledger for traceId=" + id
                            : "ledger lost for traceId=" + id);
        }
        return account;
    }

    private static String requireTraceId(String traceId) {
        if (traceId == null || traceId.isBlank()) {
            throw new IllegalArgumentException("traceId required");
        }
        return traceId.trim();
    }

    // -------------------------------------------------------------------------
    // per-trace account
    // -------------------------------------------------------------------------

    private static final class TraceAccount {
        private final String traceId;
        private final ConcurrentMap<LedgerKey, ExpectEntry> expects = new ConcurrentHashMap<>();
        private final ConcurrentMap<LedgerKey, EvidenceEntry> evidences = new ConcurrentHashMap<>();
        private final EnumSet<CompletenessReasonCode> stickyReasons =
                EnumSet.noneOf(CompletenessReasonCode.class);

        private boolean headerCommitted;
        private boolean detailsPending;
        private boolean sealed;
        private volatile boolean ledgerLost;
        private CompletenessStatus lastStatus = CompletenessStatus.PARTIAL;
        private final EnumSet<CompletenessReasonCode> lastReasons =
                EnumSet.noneOf(CompletenessReasonCode.class);

        private TraceAccount(String traceId) {
            this.traceId = traceId;
        }

        private synchronized LedgerRegisterOutcome expect(LedgerEventKind kind, String eventId) {
            ensureWritable();
            LedgerKey key = LedgerKey.of(kind, eventId);
            ExpectEntry existing = expects.get(key);
            if (existing != null) {
                return LedgerRegisterOutcome.DUPLICATE;
            }
            expects.put(key, new ExpectEntry(key, System.currentTimeMillis()));
            return LedgerRegisterOutcome.ACCEPTED;
        }

        private synchronized LedgerRegisterOutcome evidence(
                LedgerEventKind kind, String eventId, EvidenceOutcome outcome, String note) {
            ensureWritable();
            Objects.requireNonNull(outcome, "outcome");
            LedgerKey key = LedgerKey.of(kind, eventId);
            EvidenceEntry existing = evidences.get(key);
            if (existing != null) {
                if (existing.outcome == outcome
                        && Objects.equals(blankToNull(note), existing.note)) {
                    return LedgerRegisterOutcome.DUPLICATE;
                }
                return LedgerRegisterOutcome.CONFLICT;
            }
            evidences.put(
                    key, new EvidenceEntry(key, outcome, blankToNull(note), System.currentTimeMillis()));
            applyEvidenceSideEffects(kind, outcome);
            return LedgerRegisterOutcome.ACCEPTED;
        }

        private void applyEvidenceSideEffects(LedgerEventKind kind, EvidenceOutcome outcome) {
            if (outcome == EvidenceOutcome.FAILED) {
                if (kind == LedgerEventKind.DETAIL || kind == LedgerEventKind.HEADER) {
                    stickyReasons.add(CompletenessReasonCode.WRITE_FAILED);
                    sealed = true;
                } else if (kind == LedgerEventKind.EVENT) {
                    stickyReasons.add(CompletenessReasonCode.CORE_FAILED);
                    sealed = true;
                }
            } else if (outcome == EvidenceOutcome.UNCERTAIN) {
                stickyReasons.add(CompletenessReasonCode.WRITE_UNCERTAIN);
                sealed = true;
            }
        }

        private synchronized LedgerRegisterOutcome addStickyReason(CompletenessReasonCode reason) {
            ensureWritable();
            Objects.requireNonNull(reason, "reason");
            if (stickyReasons.contains(reason)) {
                return LedgerRegisterOutcome.DUPLICATE;
            }
            stickyReasons.add(reason);
            if (isUnknownForcing(reason) || isTerminalPartialReason(reason)) {
                sealed = true;
            }
            return LedgerRegisterOutcome.ACCEPTED;
        }

        private synchronized void markHeaderCommitted() {
            ensureWritable();
            headerCommitted = true;
            // Header 提交后明细默认仍可能在途
            if (!hasSuccessfulDetailEvidence()) {
                detailsPending = true;
                stickyReasons.add(CompletenessReasonCode.DETAILS_PENDING);
            }
            LedgerKey key = LedgerKey.of(LedgerEventKind.HEADER, "header");
            expects.putIfAbsent(key, new ExpectEntry(key, System.currentTimeMillis()));
            EvidenceEntry ev =
                    new EvidenceEntry(key, EvidenceOutcome.SUCCESS, null, System.currentTimeMillis());
            EvidenceEntry prev = evidences.putIfAbsent(key, ev);
            if (prev != null && prev.outcome != EvidenceOutcome.SUCCESS) {
                // 不覆盖冲突；仅保留原记录
                return;
            }
        }

        private synchronized void markDetailsPending() {
            ensureWritable();
            detailsPending = true;
            stickyReasons.add(CompletenessReasonCode.DETAILS_PENDING);
        }

        private synchronized LedgerRegisterOutcome markDetailResult(
                String detailId, EvidenceOutcome outcome) {
            ensureWritable();
            Objects.requireNonNull(outcome, "outcome");
            String id = requireId(detailId, "detailId");
            LedgerKey key = LedgerKey.of(LedgerEventKind.DETAIL, id);
            expects.putIfAbsent(key, new ExpectEntry(key, System.currentTimeMillis()));
            LedgerRegisterOutcome out = evidence(LedgerEventKind.DETAIL, id, outcome, null);
            if (out == LedgerRegisterOutcome.ACCEPTED || out == LedgerRegisterOutcome.DUPLICATE) {
                if (outcome == EvidenceOutcome.SUCCESS) {
                    // 若所有 DETAIL expect 均成功，清除 pending
                    if (allDetailExpectsSucceeded()) {
                        detailsPending = false;
                        stickyReasons.remove(CompletenessReasonCode.DETAILS_PENDING);
                    }
                } else if (outcome == EvidenceOutcome.FAILED) {
                    detailsPending = false;
                    stickyReasons.remove(CompletenessReasonCode.DETAILS_PENDING);
                    stickyReasons.add(CompletenessReasonCode.WRITE_FAILED);
                    sealed = true;
                } else {
                    detailsPending = false;
                    stickyReasons.remove(CompletenessReasonCode.DETAILS_PENDING);
                    stickyReasons.add(CompletenessReasonCode.WRITE_UNCERTAIN);
                    sealed = true;
                }
            }
            return out;
        }

        private synchronized LedgerRegisterOutcome markQueueDropped(String dropId) {
            ensureWritable();
            String id = requireId(dropId, "dropId");
            LedgerRegisterOutcome expectOut = expect(LedgerEventKind.QUEUE_DROP, id);
            LedgerRegisterOutcome evOut =
                    evidence(LedgerEventKind.QUEUE_DROP, id, EvidenceOutcome.FAILED, "QUEUE_DROPPED");
            stickyReasons.add(CompletenessReasonCode.QUEUE_DROPPED);
            sealed = true;
            if (expectOut == LedgerRegisterOutcome.CONFLICT || evOut == LedgerRegisterOutcome.CONFLICT) {
                return LedgerRegisterOutcome.CONFLICT;
            }
            if (expectOut == LedgerRegisterOutcome.DUPLICATE && evOut == LedgerRegisterOutcome.DUPLICATE) {
                return LedgerRegisterOutcome.DUPLICATE;
            }
            return LedgerRegisterOutcome.ACCEPTED;
        }

        private synchronized void markLedgerLost() {
            ledgerLost = true;
            sealed = true;
            stickyReasons.add(CompletenessReasonCode.LEDGER_LOST);
            // 清空证据链，避免用残片推断 COMPLETE
            expects.clear();
            evidences.clear();
            headerCommitted = false;
            detailsPending = false;
            lastStatus = CompletenessStatus.UNKNOWN;
            lastReasons.clear();
            lastReasons.add(CompletenessReasonCode.LEDGER_LOST);
        }

        private synchronized void seal() {
            sealed = true;
        }

        private synchronized TraceCompletenessView reconcile() {
            if (ledgerLost) {
                return snapshotLost();
            }
            EnumSet<CompletenessReasonCode> reasons = computeReasons();
            CompletenessStatus status = decideStatus(reasons);
            // 硬失败类 PARTIAL：自动封印，迟到证据不得升 COMPLETE
            if (status == CompletenessStatus.PARTIAL && containsTerminalPartial(reasons)) {
                sealed = true;
            }
            if (status == CompletenessStatus.UNKNOWN) {
                sealed = true;
            }
            lastStatus = status;
            lastReasons.clear();
            lastReasons.addAll(reasons);
            return snapshot(true);
        }

        private synchronized TraceCompletenessView snapshot(boolean afterReconcile) {
            if (ledgerLost) {
                return snapshotLost();
            }
            EnumSet<CompletenessReasonCode> reasons =
                    afterReconcile && !lastReasons.isEmpty()
                            ? EnumSet.copyOf(lastReasons)
                            : computeReasons();
            CompletenessStatus status =
                    afterReconcile ? lastStatus : decideStatus(reasons);
            return TraceCompletenessView.of(
                    traceId,
                    status,
                    reasons,
                    expects.size(),
                    evidences.size(),
                    headerCommitted,
                    detailsPending,
                    sealed,
                    false,
                    true);
        }

        private TraceCompletenessView snapshotLost() {
            return TraceCompletenessView.of(
                    traceId,
                    CompletenessStatus.UNKNOWN,
                    EnumSet.of(CompletenessReasonCode.LEDGER_LOST),
                    0,
                    0,
                    false,
                    false,
                    true,
                    true,
                    false);
        }

        private EnumSet<CompletenessReasonCode> computeReasons() {
            EnumSet<CompletenessReasonCode> reasons = EnumSet.copyOf(stickyReasons);

            if (detailsPending) {
                reasons.add(CompletenessReasonCode.DETAILS_PENDING);
            } else {
                reasons.remove(CompletenessReasonCode.DETAILS_PENDING);
            }

            for (ExpectEntry expect : expects.values()) {
                EvidenceEntry ev = evidences.get(expect.key);
                if (ev == null || ev.outcome != EvidenceOutcome.SUCCESS) {
                    if (expect.key.kind == LedgerEventKind.SPAN) {
                        reasons.add(CompletenessReasonCode.SPAN_NOT_CLOSED);
                    } else if (expect.key.kind == LedgerEventKind.DETAIL) {
                        if (ev == null) {
                            reasons.add(CompletenessReasonCode.MISSING_DETAIL);
                        } else if (ev.outcome == EvidenceOutcome.FAILED) {
                            reasons.add(CompletenessReasonCode.WRITE_FAILED);
                        } else if (ev.outcome == EvidenceOutcome.UNCERTAIN) {
                            reasons.add(CompletenessReasonCode.WRITE_UNCERTAIN);
                        }
                    } else if (expect.key.kind == LedgerEventKind.QUEUE_DROP) {
                        reasons.add(CompletenessReasonCode.QUEUE_DROPPED);
                    } else if (ev == null) {
                        reasons.add(CompletenessReasonCode.MISSING_DETAIL);
                    } else if (ev.outcome == EvidenceOutcome.FAILED) {
                        reasons.add(CompletenessReasonCode.CORE_FAILED);
                    } else if (ev.outcome == EvidenceOutcome.UNCERTAIN) {
                        reasons.add(CompletenessReasonCode.WRITE_UNCERTAIN);
                    }
                }
            }
            return reasons;
        }

        private CompletenessStatus decideStatus(Set<CompletenessReasonCode> reasons) {
            if (ledgerLost || reasons.contains(CompletenessReasonCode.LEDGER_LOST)) {
                return CompletenessStatus.UNKNOWN;
            }
            for (CompletenessReasonCode r : reasons) {
                if (isUnknownForcing(r)) {
                    return CompletenessStatus.UNKNOWN;
                }
            }
            boolean allSuccess = !expects.isEmpty() && allExpectsSucceeded();
            boolean noBlocking = reasons.isEmpty();
            if (sealed) {
                // 封印后绝升 COMPLETE；若仅剩可解析空原因且全成功，仍保持 PARTIAL（迟到证据场景）
                if (allSuccess && noBlocking) {
                    return CompletenessStatus.PARTIAL;
                }
                return CompletenessStatus.PARTIAL;
            }
            if (allSuccess && noBlocking) {
                return CompletenessStatus.COMPLETE;
            }
            return CompletenessStatus.PARTIAL;
        }

        private boolean allExpectsSucceeded() {
            for (ExpectEntry expect : expects.values()) {
                EvidenceEntry ev = evidences.get(expect.key);
                if (ev == null || ev.outcome != EvidenceOutcome.SUCCESS) {
                    return false;
                }
            }
            return true;
        }

        private boolean allDetailExpectsSucceeded() {
            boolean any = false;
            for (ExpectEntry expect : expects.values()) {
                if (expect.key.kind != LedgerEventKind.DETAIL) {
                    continue;
                }
                any = true;
                EvidenceEntry ev = evidences.get(expect.key);
                if (ev == null || ev.outcome != EvidenceOutcome.SUCCESS) {
                    return false;
                }
            }
            // 无显式 DETAIL expect 时，用「至少一条成功 DETAIL evidence」视为明细完成
            if (!any) {
                return hasSuccessfulDetailEvidence();
            }
            return true;
        }

        private boolean hasSuccessfulDetailEvidence() {
            for (EvidenceEntry ev : evidences.values()) {
                if (ev.key.kind == LedgerEventKind.DETAIL && ev.outcome == EvidenceOutcome.SUCCESS) {
                    return true;
                }
            }
            return false;
        }

        private void ensureWritable() {
            if (ledgerLost) {
                throw new IllegalStateException("ledger lost for traceId=" + traceId);
            }
        }

        private static boolean isUnknownForcing(CompletenessReasonCode r) {
            return r == CompletenessReasonCode.LEDGER_LOST
                    || r == CompletenessReasonCode.WRITE_UNCERTAIN
                    || r == CompletenessReasonCode.CONTEXT_LOST
                    || r == CompletenessReasonCode.LEGACY;
        }

        private static boolean isTerminalPartialReason(CompletenessReasonCode r) {
            return r == CompletenessReasonCode.WRITE_FAILED
                    || r == CompletenessReasonCode.QUEUE_DROPPED
                    || r == CompletenessReasonCode.CORE_FAILED
                    || r == CompletenessReasonCode.SHUTDOWN_DISCARD;
        }

        private static boolean containsTerminalPartial(Set<CompletenessReasonCode> reasons) {
            for (CompletenessReasonCode r : reasons) {
                if (isTerminalPartialReason(r)) {
                    return true;
                }
            }
            return false;
        }

        private static String requireId(String id, String name) {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException(name + " required");
            }
            return id.trim();
        }

        private static String blankToNull(String v) {
            if (v == null || v.isBlank()) {
                return null;
            }
            return v.trim();
        }
    }

    private record LedgerKey(LedgerEventKind kind, String id) {
        static LedgerKey of(LedgerEventKind kind, String id) {
            Objects.requireNonNull(kind, "kind");
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("eventId required");
            }
            return new LedgerKey(kind, id.trim());
        }
    }

    private record ExpectEntry(LedgerKey key, long createdAtMs) {}

    private record EvidenceEntry(
            LedgerKey key, EvidenceOutcome outcome, String note, long completedAtMs) {}
}
