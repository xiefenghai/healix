package com.healix.obs.sidecar;

import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.observation.ObservationClock;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SystemObservationClock;
import com.healix.obs.attribution.MembershipTenantLookup;
import com.healix.obs.attribution.PatientOrgMembershipTenantLookup;
import com.healix.obs.attribution.TenantAttributionService;
import com.healix.obs.collection.CollectionPolicy;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.healix.obs.detail.BatchingDetailSink;
import com.healix.obs.detail.JdbcObsDetailStore;
import com.healix.obs.detail.ObsDetailBatchWriter;
import com.healix.obs.detail.ObsDetailRegistry;
import com.healix.obs.fulltrace.FullTraceBridge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 生产观测运行时：装配 Pipeline、Attribution、Sidecar 与写入线程。
 *
 * <p>Membership 查询只发生在写入线程的核心事务之前（见 {@link PendingCoreTxnHandler}）。
 */
public final class ObservationRuntime implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(ObservationRuntime.class);
    private static final long TICK_INTERVAL_MS = 50L;

    public enum State {
        DISABLED,
        DEGRADED,
        ACTIVE
    }

    private final State state;
    private final ObservationPipeline pipeline;
    private final ObservationSidecar sidecar;
    private final TenantAttributionService attribution;
    private final CollectionPolicy collectionPolicy;
    private final FullTraceBridge fullTraceBridge;
    private final ScheduledExecutorService writerExecutor;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final String degradeReason;

    private ObservationRuntime(
            State state,
            ObservationPipeline pipeline,
            ObservationSidecar sidecar,
            TenantAttributionService attribution,
            CollectionPolicy collectionPolicy,
            FullTraceBridge fullTraceBridge,
            ScheduledExecutorService writerExecutor,
            String degradeReason) {
        this.state = state;
        this.pipeline = pipeline;
        this.sidecar = sidecar;
        this.attribution = attribution;
        this.collectionPolicy = collectionPolicy;
        this.fullTraceBridge = fullTraceBridge;
        this.writerExecutor = writerExecutor;
        this.degradeReason = degradeReason;
    }

    public static ObservationRuntime disabled() {
        return new ObservationRuntime(State.DISABLED, null, null, null, null, null, null, null);
    }

    public static ObservationRuntime degraded(String reason) {
        return new ObservationRuntime(State.DEGRADED, null, null, null, null, null, null, reason);
    }

    public static ObservationRuntime bootstrap(
            ObservationProperties properties,
            ObservationWriteSupport writeSupport,
            PatientOrgMembershipMapper membershipMapper) {
        Objects.requireNonNull(properties, "properties");
        Objects.requireNonNull(writeSupport, "writeSupport");
        if (!properties.isEnabled()) {
            log.info("healix.obs.enabled=false，跳过 ObservationRuntime / Sidecar");
            return disabled();
        }
        if (writeSupport.state() != ObservationWriteSupport.State.READY) {
            String reason = writeSupport.degradeReason().orElse(writeSupport.state().name());
            log.warn("观测写入未就绪（{}），Sidecar 不安装", reason);
            return degraded(reason);
        }
        DataSource obsDs = writeSupport.dataSource().orElseThrow();
        ObsCoreTxnWriter writer = writeSupport.writer().orElseThrow();
        ObsWriteCounters counters = writeSupport.counters();
        ObservationClock clock = SystemObservationClock.INSTANCE;

        MembershipTenantLookup lookup;
        if (membershipMapper != null) {
            lookup = new PatientOrgMembershipTenantLookup(membershipMapper);
            log.info("Patient Membership Lookup 已接入业务 Mapper（写入线程使用）");
        } else {
            log.warn("PatientOrgMembershipMapper 不可用，Patient 归属将降级为 TENANT_UNAFFILIATED");
            lookup = peopleId -> List.of();
        }
        TenantAttributionService attribution = new TenantAttributionService(lookup);

        ObsDetailRegistry registry = new ObsDetailRegistry();
        int statementTimeoutMs = properties.getDatasource().getStatementTimeoutMs();
        ObsDetailBatchWriter detailWriter =
                new ObsDetailBatchWriter(obsDs, new JdbcObsDetailStore(statementTimeoutMs), counters);
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        PendingCoreTxnHandler handler = new PendingCoreTxnHandler(writer, attribution);
        ObservationPipeline pipeline = new ObservationPipeline(clock, handler, registry, sink, counters);

        // D13：与 healix.obs.enabled 独立；配置默认 OFF（NeverSample 等价）
        boolean d13 = properties.getSuccessDetail().isBoundedFullAttempt();
        CollectionPolicy collectionPolicy = CollectionPolicy.fromD13Enabled(d13);
        if (d13) {
            log.warn(
                    "D13 success-detail.bounded-full-attempt=ON — 非生产授权开关；仅受控测试环境可验证，不得用于生产采集");
        }
        FullTraceBridge fullTraceBridge = new FullTraceBridge();
        sink.setEvidenceListener(fullTraceBridge);
        ObservationSidecar sidecar =
                new ObservationSidecar(pipeline, collectionPolicy, clock, fullTraceBridge);

        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "healix-obs-writer");
            t.setDaemon(true);
            return t;
        });
        ObservationRuntime runtime =
                new ObservationRuntime(
                        State.ACTIVE,
                        pipeline,
                        sidecar,
                        attribution,
                        collectionPolicy,
                        fullTraceBridge,
                        executor,
                        null);
        AgentExecutionLog.setObserver(sidecar);
        executor.scheduleWithFixedDelay(
                () -> {
                    try {
                        pipeline.tick();
                    } catch (Throwable t) {
                        log.debug("obs writer tick failed", t);
                    }
                },
                TICK_INTERVAL_MS,
                TICK_INTERVAL_MS,
                TimeUnit.MILLISECONDS);
        log.info(
                "ObservationRuntime 已激活：Sidecar 已挂到 AgentExecutionLog，写入线程间隔 {}ms，D13={}，profile={}",
                TICK_INTERVAL_MS,
                collectionPolicy.isD13Enabled() ? "ON" : "OFF",
                collectionPolicy.snapshotProfile().version());
        return runtime;
    }

    /**
     * 测试装配：内存 Pipeline + Sidecar + {@link CollectionPolicy}；不启动调度线程（由测试 tick）。
     */
    public static ObservationRuntime forTest(
            ObservationPipeline pipeline,
            CollectionPolicy collectionPolicy,
            ObservationClock clock,
            TenantAttributionService attribution) {
        return forTest(pipeline, collectionPolicy, clock, attribution, new FullTraceBridge());
    }

    public static ObservationRuntime forTest(
            ObservationPipeline pipeline,
            CollectionPolicy collectionPolicy,
            ObservationClock clock,
            TenantAttributionService attribution,
            FullTraceBridge fullTraceBridge) {
        FullTraceBridge bridge = fullTraceBridge == null ? new FullTraceBridge() : fullTraceBridge;
        pipeline.detailSink().setEvidenceListener(bridge);
        ObservationSidecar sidecar = new ObservationSidecar(pipeline, collectionPolicy, clock, bridge);
        AgentExecutionLog.setObserver(sidecar);
        return new ObservationRuntime(
                State.ACTIVE, pipeline, sidecar, attribution, collectionPolicy, bridge, null, null);
    }

    public State state() {
        return state;
    }

    public boolean active() {
        return state == State.ACTIVE;
    }

    public Optional<ObservationPipeline> pipeline() {
        return Optional.ofNullable(pipeline);
    }

    public Optional<ObservationSidecar> sidecar() {
        return Optional.ofNullable(sidecar);
    }

    public Optional<TenantAttributionService> attribution() {
        return Optional.ofNullable(attribution);
    }

    public Optional<CollectionPolicy> collectionPolicy() {
        return Optional.ofNullable(collectionPolicy);
    }

    public Optional<FullTraceBridge> fullTraceBridge() {
        return Optional.ofNullable(fullTraceBridge);
    }

    public Optional<String> degradeReason() {
        return Optional.ofNullable(degradeReason);
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        if (AgentExecutionLog.getObserver() == sidecar) {
            AgentExecutionLog.setObserver(null);
        }
        if (writerExecutor != null) {
            writerExecutor.shutdownNow();
            try {
                writerExecutor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (pipeline != null) {
            try {
                pipeline.shutdown();
            } catch (Throwable t) {
                log.debug("obs pipeline shutdown failed", t);
            }
        }
    }
}
