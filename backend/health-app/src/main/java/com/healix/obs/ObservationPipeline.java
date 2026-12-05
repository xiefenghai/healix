package com.healix.obs;

import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.agent.observation.ObservationClock;
import com.healix.agent.observation.ObservationKernel;
import com.healix.agent.observation.QueueKind;
import com.healix.agent.observation.QueueOfferResult;
import com.healix.obs.attribution.MembershipTenantLookup;
import com.healix.obs.attribution.TenantAttributionService;
import com.healix.obs.core.ObsCorePendingRequest;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.ObsCoreWriteRequest;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.healix.obs.detail.BatchingDetailSink;
import com.healix.obs.detail.ObsDetailPayload;
import com.healix.obs.detail.ObsDetailRegistry;

import java.util.Objects;

/**
 * 衔接批次 1 内核、批次 5 归属、批次 3 核心事务与批次 4 明细批写。
 * 请求侧由 {@code ObservationSidecar} 非阻塞 {@code offer*}；写入线程驱动 {@link #tick()}。
 */
public final class ObservationPipeline {

    private final ObservationClock clock;
    private final ObservationKernel kernel;
    private final PendingCoreTxnHandler coreHandler;
    private final ObsDetailRegistry detailRegistry;
    private final BatchingDetailSink detailSink;
    private final ObsWriteCounters counters;

    public ObservationPipeline(
            ObservationClock clock,
            PendingCoreTxnHandler coreHandler,
            ObsDetailRegistry detailRegistry,
            BatchingDetailSink detailSink,
            ObsWriteCounters counters) {
        this.clock = Objects.requireNonNull(clock);
        this.coreHandler = Objects.requireNonNull(coreHandler);
        this.detailRegistry = Objects.requireNonNull(detailRegistry);
        this.detailSink = Objects.requireNonNull(detailSink);
        this.counters = Objects.requireNonNull(counters);
        if (detailSink.isClosed()) {
            throw new IllegalArgumentException("detailSink already closed");
        }
        this.kernel = new ObservationKernel(clock, coreHandler, detailSink);
    }

    public ObservationKernel kernel() {
        return kernel;
    }

    public PendingCoreTxnHandler coreHandler() {
        return coreHandler;
    }

    public ObsDetailRegistry detailRegistry() {
        return detailRegistry;
    }

    public BatchingDetailSink detailSink() {
        return detailSink;
    }

    public ObsWriteCounters counters() {
        return counters;
    }

    /**
     * 请求侧入队：只登记待归属载荷，不查 Membership、不打开业务库。
     */
    public QueueOfferResult offerCore(ObsCorePendingRequest pending) {
        coreHandler.registerPending(pending);
        return kernel.offerCore(pending.traceId());
    }

    /**
     * 已归属核心请求（批次 3/4 回归）。跳过 Membership。
     */
    public QueueOfferResult offerAttributedCore(ObsCoreWriteRequest request) {
        coreHandler.register(request);
        return kernel.offerCore(request.traceId());
    }

    public QueueOfferResult offerSuccessDetail(ObsDetailPayload payload, DetailSampleStrategy strategy) {
        ObsDetailRegistry.RegisterOutcome reg = detailRegistry.register(payload);
        if (reg != ObsDetailRegistry.RegisterOutcome.REGISTERED) {
            // 迟到 tombstone / 已 ACCEPTED：不入队；非成功 Evidence（≠ WRITE_UNCERTAIN）
            return QueueOfferResult.notSampled();
        }
        QueueOfferResult result =
                kernel.offerSuccessDetail(payload.traceId(), payload.detailId(), strategy);
        applyOfferToRegistry(payload.detailId(), result);
        return result;
    }

    public QueueOfferResult offerKeepDetail(ObsDetailPayload payload) {
        ObsDetailRegistry.RegisterOutcome reg = detailRegistry.register(payload);
        if (reg != ObsDetailRegistry.RegisterOutcome.REGISTERED) {
            // keep 路径同样禁止复活；用 SHUTDOWN 语义表示未入队终态拒绝（非 FULL）
            return QueueOfferResult.shutdown(QueueKind.DETAIL_KEEP);
        }
        QueueOfferResult result = kernel.offerKeepDetail(payload.traceId(), payload.detailId());
        applyOfferToRegistry(payload.detailId(), result);
        return result;
    }

    /**
     * C1：ACCEPTED → markAccepted（此后 clear 禁止）；NOT_SAMPLED / FULL / SHUTDOWN → clear(detailId)。
     */
    private void applyOfferToRegistry(String detailId, QueueOfferResult result) {
        if (result.accepted()) {
            detailRegistry.markAccepted(detailId);
            return;
        }
        detailRegistry.clear(detailId);
    }

    /** 先跑内核一轮（含写入线程归属+核心事务），再按 200 条 / 200ms 刷明细。 */
    public void tick() {
        kernel.tick();
        detailSink.flushDue(clock.epochMilli());
    }

    public void flushDetailsNow() {
        detailSink.flushNow();
    }

    /** v0.2.2：先关明细缓冲（丢弃未刷库），再关内核暂存。无 2000ms flush。 */
    public void shutdown() {
        detailSink.shutdown();
        kernel.shutdown();
    }

    public static ObservationPipeline create(
            ObservationClock clock,
            ObsCoreTxnWriter coreWriter,
            ObsDetailRegistry registry,
            BatchingDetailSink sink,
            ObsWriteCounters counters) {
        return create(clock, coreWriter, registry, sink, counters, TenantAttributionService.withoutMembershipLookup());
    }

    public static ObservationPipeline create(
            ObservationClock clock,
            ObsCoreTxnWriter coreWriter,
            ObsDetailRegistry registry,
            BatchingDetailSink sink,
            ObsWriteCounters counters,
            MembershipTenantLookup membershipLookup) {
        return create(
                clock,
                coreWriter,
                registry,
                sink,
                counters,
                new TenantAttributionService(membershipLookup));
    }

    public static ObservationPipeline create(
            ObservationClock clock,
            ObsCoreTxnWriter coreWriter,
            ObsDetailRegistry registry,
            BatchingDetailSink sink,
            ObsWriteCounters counters,
            TenantAttributionService attribution) {
        return new ObservationPipeline(
                clock,
                new PendingCoreTxnHandler(coreWriter, attribution),
                registry,
                sink,
                counters);
    }
}
