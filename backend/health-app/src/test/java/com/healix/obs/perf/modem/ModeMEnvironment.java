package com.healix.obs.perf.modem;

import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.agent.observation.ObservationClock;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.detail.BatchingDetailSink;
import com.healix.obs.detail.InMemoryObsDetailStore;
import com.healix.obs.detail.NoopDataSource;
import com.healix.obs.detail.ObsDetailBatchWriter;
import com.healix.obs.detail.ObsDetailRegistry;

import javax.sql.DataSource;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * Mode-M 隔离环境：独立内存 Pipeline + InMemory Store。
 *
 * <p>不连接 DB / Redis / MQ；不修改 {@code ObservationRuntime} / 生产采样开关；
 * 不启动 Spring。供 PERF 前置与自动化测试使用，<strong>本批不施加压力</strong>。
 */
public final class ModeMEnvironment implements AutoCloseable {

    public static final String MODE = "M";

    /** 隔离 Pipeline 可用的 ALWAYS 替身；不作用于生产 Runtime。 */
    public static final DetailSampleStrategy ALWAYS_SAMPLE = traceId -> true;

    private static final AtomicReference<ModeMEnvironment> ACTIVE = new AtomicReference<>();

    private final ObservationClock clock;
    private final SettableObservationClock settableClock;
    private final InMemoryObsCoreStore coreStore;
    private final InMemoryObsDetailStore detailStore;
    private final ObsWriteCounters counters;
    private final ObservationPipeline pipeline;
    private final DataSource coreDataSource;
    private final DataSource detailDataSource;
    private final AtomicBoolean stopped = new AtomicBoolean(false);
    private final long startedAtEpochMilli;

    private ModeMEnvironment(
            ObservationClock clock,
            SettableObservationClock settableClock,
            InMemoryObsCoreStore coreStore,
            InMemoryObsDetailStore detailStore,
            ObsWriteCounters counters,
            ObservationPipeline pipeline,
            DataSource coreDataSource,
            DataSource detailDataSource) {
        this.clock = clock;
        this.settableClock = settableClock;
        this.coreStore = coreStore;
        this.detailStore = detailStore;
        this.counters = counters;
        this.pipeline = pipeline;
        this.coreDataSource = coreDataSource;
        this.detailDataSource = detailDataSource;
        this.startedAtEpochMilli = System.currentTimeMillis();
    }

    /** 启动 Mode-M：先隔离校验，再装配内存 Pipeline（可控时钟）。 */
    public static ModeMEnvironment start() {
        return start(System::getenv, System::getProperty);
    }

    /** 启动 Mode-M（自定义时钟，供 Driver 墙钟并发）。 */
    public static ModeMEnvironment start(ObservationClock clock) {
        return start(System::getenv, System::getProperty, clock);
    }

    /** 测试/驱动：可注入 env/prop 读取与时钟。 */
    public static ModeMEnvironment start(
            Function<String, String> env, Function<String, String> prop) {
        return start(env, prop, new SettableObservationClock(1_000L));
    }

    /** 测试/驱动：可注入 env/prop 与时钟。 */
    public static ModeMEnvironment start(
            Function<String, String> env, Function<String, String> prop, ObservationClock clock) {
        ModeMIsolationGuard.assertIsolated(env, prop);
        Objects.requireNonNull(clock, "clock");

        InMemoryObsCoreStore coreStore = new InMemoryObsCoreStore();
        InMemoryObsDetailStore detailStore = new InMemoryObsDetailStore();
        ObsWriteCounters counters = new ObsWriteCounters();

        InMemoryDataSource coreDs = new InMemoryDataSource(coreStore);
        NoopDataSource detailDs = new NoopDataSource();
        ModeMIsolationGuard.assertMemoryDataSource("core", coreDs);
        ModeMIsolationGuard.assertMemoryDataSource("detail", detailDs);

        ObsCoreTxnWriter coreWriter = new ObsCoreTxnWriter(coreDs, coreStore, counters, millis -> {
        });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter =
                new ObsDetailBatchWriter(detailDs, detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        ObservationPipeline pipeline =
                ObservationPipeline.create(clock, coreWriter, registry, sink, counters);

        SettableObservationClock settable =
                clock instanceof SettableObservationClock s ? s : null;
        ModeMEnvironment envInstance = new ModeMEnvironment(
                clock, settable, coreStore, detailStore, counters, pipeline, coreDs, detailDs);
        ModeMEnvironment previous = ACTIVE.getAndSet(envInstance);
        if (previous != null && !previous.stopped.get()) {
            previous.stopQuietly();
        }
        return envInstance;
    }

    /** 健康检查；已 stop 则 DOWN。再次执行隔离守卫。 */
    public ModeMHealth health() {
        return health(System::getenv, System::getProperty);
    }

    ModeMHealth health(Function<String, String> env, Function<String, String> prop) {
        try {
            ModeMIsolationGuard.assertIsolated(env, prop);
            ModeMIsolationGuard.assertMemoryDataSource("core", coreDataSource);
            ModeMIsolationGuard.assertMemoryDataSource("detail", detailDataSource);
        } catch (ModeMIsolationViolation ex) {
            return new ModeMHealth(
                    "DOWN",
                    MODE,
                    false,
                    false,
                    false,
                    pipeline.detailSink().isClosed(),
                    detailStore.allWritten().size(),
                    "isolation failed: " + ex.getMessage());
        }

        if (stopped.get()) {
            return new ModeMHealth(
                    "DOWN",
                    MODE,
                    false,
                    true,
                    true,
                    true,
                    detailStore.allWritten().size(),
                    "stopped");
        }

        boolean sinkClosed = pipeline.detailSink().isClosed();
        boolean ready = !sinkClosed;
        return new ModeMHealth(
                ready ? "UP" : "DOWN",
                MODE,
                ready,
                true,
                true,
                sinkClosed,
                detailStore.allWritten().size(),
                ready ? "mode-m memory pipeline ready" : "detail sink closed");
    }

    /** 停止：shutdown Pipeline，清除活动引用。可重复调用。 */
    public void stop() {
        if (!stopped.compareAndSet(false, true)) {
            return;
        }
        try {
            pipeline.shutdown();
        } finally {
            ACTIVE.compareAndSet(this, null);
        }
    }

    private void stopQuietly() {
        try {
            stop();
        } catch (RuntimeException ignored) {
            stopped.set(true);
            ACTIVE.compareAndSet(this, null);
        }
    }

    @Override
    public void close() {
        stop();
    }

    public ObservationPipeline pipeline() {
        ensureRunning();
        return pipeline;
    }

    public InMemoryObsCoreStore coreStore() {
        return coreStore;
    }

    public InMemoryObsDetailStore detailStore() {
        return detailStore;
    }

    public ObsWriteCounters counters() {
        return counters;
    }

    public ObservationClock clock() {
        return clock;
    }

    /** 可控时钟（若启动时使用 {@link SettableObservationClock}）。 */
    public Optional<SettableObservationClock> settableClock() {
        return Optional.ofNullable(settableClock);
    }

    /** 隔离环境可用的 ALWAYS 替身；不开启生产成功明细采集。 */
    public DetailSampleStrategy alwaysSampleStrategy() {
        return ALWAYS_SAMPLE;
    }

    public boolean isStopped() {
        return stopped.get();
    }

    public long startedAtEpochMilli() {
        return startedAtEpochMilli;
    }

    /** 当前进程内活动实例（若有）。 */
    public static ModeMEnvironment active() {
        return ACTIVE.get();
    }

    /**
     * CLI / 脚本入口：{@code start} | {@code health} | {@code stop}。
     * 本批自动化测试使用 API；不在本批保持常驻进程。
     */
    public static void main(String[] args) {
        String cmd = args != null && args.length > 0 ? args[0].trim().toLowerCase() : "";
        switch (cmd) {
            case "start" -> {
                ModeMEnvironment env = start();
                ModeMHealth h = env.health();
                System.out.println(formatHealth(h));
                if (!h.up()) {
                    env.stop();
                    System.exit(2);
                }
                System.out.println("mode-m started pidHints=in-process; call stop to shutdown");
            }
            case "health" -> {
                ModeMEnvironment env = ACTIVE.get();
                if (env == null) {
                    System.out.println("status=DOWN mode=M message=not-started");
                    System.exit(1);
                }
                ModeMHealth h = env.health();
                System.out.println(formatHealth(h));
                System.exit(h.up() ? 0 : 1);
            }
            case "stop" -> {
                ModeMEnvironment env = ACTIVE.get();
                if (env == null) {
                    System.out.println("status=DOWN mode=M message=not-started");
                    return;
                }
                env.stop();
                System.out.println("status=DOWN mode=M message=stopped");
            }
            default -> {
                System.err.println("usage: ModeMEnvironment <start|health|stop>");
                System.exit(64);
            }
        }
    }

    private void ensureRunning() {
        if (stopped.get()) {
            throw new IllegalStateException("Mode-M environment already stopped");
        }
    }

    private static String formatHealth(ModeMHealth h) {
        Objects.requireNonNull(h);
        return "status=" + h.status()
                + " mode=" + h.mode()
                + " pipelineReady=" + h.pipelineReady()
                + " detailWritten=" + h.detailWritten()
                + " message=" + h.message();
    }
}
