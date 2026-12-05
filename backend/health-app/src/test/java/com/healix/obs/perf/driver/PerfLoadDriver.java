package com.healix.obs.perf.driver;

import com.healix.agent.observation.QueueOfferResult;
import com.healix.agent.observation.QueueOfferStatus;
import com.healix.agent.observation.fulltrace.CompletenessLedger;
import com.healix.agent.observation.fulltrace.CompletenessStatus;
import com.healix.agent.observation.fulltrace.EvidenceOutcome;
import com.healix.agent.observation.fulltrace.LedgerEventKind;
import com.healix.agent.observation.fulltrace.TraceCompletenessView;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.core.ObsCoreWriteRequest;
import com.healix.obs.detail.ObsModelDetail;
import com.healix.obs.detail.ObsToolDetail;
import com.healix.obs.perf.modem.ModeMEnvironment;
import com.healix.obs.perf.modem.ModeMIsolationGuard;

import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;

/**
 * Mode-M 独立负载驱动。A 轨真实 Pipeline；B 轨 L2 为模拟。
 *
 * <p>不连接外部 DB/Redis/Kafka；不修改生产配置；不开启生产成功明细采集。
 * 正式压测须另授；本类默认受 {@link PerfDriverConfig} 安全阀约束。
 */
public final class PerfLoadDriver {

    private final AtomicBoolean stopRequested = new AtomicBoolean(false);
    private volatile String stopReason = "completed";

    public void requestStop(String reason) {
        stopReason = reason == null ? "stop-requested" : reason;
        stopRequested.set(true);
    }

    public PerfRunResult run(PerfDriverConfig config) {
        return run(config, System::getenv, System::getProperty);
    }

    PerfRunResult run(
            PerfDriverConfig config,
            Function<String, String> env,
            Function<String, String> prop) {
        Objects.requireNonNull(config, "config");
        config.validate();
        ModeMIsolationGuard.assertIsolated(env, prop);

        String runId = "perf-" + config.scenario().name() + "-"
                + Instant.now().toString().replace(':', '-').replace('.', '-')
                + "-" + UUID.randomUUID().toString().substring(0, 8);

        stopRequested.set(false);
        stopReason = "completed";

        PerfTrackAMetrics trackA = new PerfTrackAMetrics();
        PerfTrackBMetrics trackB = config.trackB() ? new PerfTrackBMetrics() : null;
        CompletenessLedger ledger = config.trackB() ? new CompletenessLedger() : null;
        Set<String> openedTraces = ConcurrentHashMap.newKeySet();

        Instant startedAt = Instant.now();
        long deadline = config.durationMs() > 0
                ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.durationMs())
                : Long.MAX_VALUE;
        // 绝对墙钟保护：即使 duration=0（仅 maxRequests），也不得超过安全阀
        long hardDeadline = System.nanoTime()
                + TimeUnit.MILLISECONDS.toNanos(PerfDriverConfig.SAFETY_MAX_DURATION_MS);

        ModeMEnvironment modeM = ModeMEnvironment.start(env, prop, new PerfWallClock());
        try {
            if (config.injectDetailWriteFailure()) {
                modeM.detailStore().injectPerfDataError();
            }

            ObservationPipeline pipeline = modeM.pipeline();
            AtomicLong requestSeq = new AtomicLong();
            CountDownLatch workersDone = new CountDownLatch(config.concurrency());

            ExecutorService workers = Executors.newFixedThreadPool(
                    config.concurrency(),
                    r -> {
                        Thread t = new Thread(r, "perf-driver-worker");
                        t.setDaemon(true);
                        return t;
                    });
            ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "perf-driver-writer");
                t.setDaemon(true);
                return t;
            });

            AtomicBoolean writerRun = new AtomicBoolean(true);
            Future<?> writerFuture = writer.submit(() -> writerLoop(modeM, config, trackA, writerRun));

            long burstUntil = config.burstMultiplier() > 1.0
                    ? System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.burstWindowMs())
                    : 0L;

            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < config.concurrency(); i++) {
                futures.add(workers.submit(() -> {
                    try {
                        workerLoop(
                                pipeline,
                                config,
                                trackA,
                                trackB,
                                ledger,
                                openedTraces,
                                requestSeq,
                                deadline,
                                hardDeadline,
                                burstUntil);
                    } finally {
                        workersDone.countDown();
                    }
                }));
            }

            boolean finishedClean = workersDone.await(
                    PerfDriverConfig.SAFETY_MAX_DURATION_MS + 5_000L, TimeUnit.MILLISECONDS);
            if (!finishedClean) {
                requestStop("worker-await-timeout");
            }
            for (Future<?> f : futures) {
                f.cancel(true);
            }

            writerRun.set(false);
            writerFuture.cancel(true);
            workers.shutdownNow();
            writer.shutdownNow();
            workers.awaitTermination(2, TimeUnit.SECONDS);
            writer.awaitTermination(2, TimeUnit.SECONDS);

            if (!config.pauseWriter()) {
                pipeline.tick();
                pipeline.flushDetailsNow();
            }

            if (config.shutdownAtEnd()) {
                pipeline.shutdown();
            } else if (!config.pauseWriter()) {
                pipeline.tick();
                pipeline.flushDetailsNow();
            }

            trackA.setEndOfRunPersistence(
                    modeM.coreStore().headerCount(),
                    modeM.detailStore().allWritten().size(),
                    modeM.pipeline().kernel().counters().queueDroppedSample(),
                    modeM.pipeline().kernel().counters().queueDroppedCore(),
                    modeM.pipeline().kernel().counters().queueDroppedKeep(),
                    modeM.counters().detailShutdownDiscarded(),
                    modeM.counters().writeFail());

            // 对已落盘明细补 B 轨 Evidence（模拟 WRITTEN），与入队 ACCEPTED 分离
            if (ledger != null && trackB != null) {
                backfillSimulatedWrittenEvidence(modeM, ledger, trackB, openedTraces);
            }

        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            requestStop("interrupted");
        } finally {
            if (!modeM.isStopped()) {
                modeM.stop();
            }
        }

        Instant finishedAt = Instant.now();
        long wall = Math.max(0, finishedAt.toEpochMilli() - startedAt.toEpochMilli());
        boolean early = stopRequested.get() && !"completed".equals(stopReason);
        return new PerfRunResult(
                runId,
                config.scenario(),
                startedAt,
                finishedAt,
                wall,
                early,
                stopReason,
                config,
                trackA,
                trackB);
    }

    private void writerLoop(
            ModeMEnvironment modeM,
            PerfDriverConfig config,
            PerfTrackAMetrics trackA,
            AtomicBoolean writerRun) {
        ObservationPipeline pipeline = modeM.pipeline();
        while (writerRun.get() && !stopRequested.get()) {
            if (config.pauseWriter()) {
                sleepQuiet(2);
                sampleDepth(modeM, trackA);
                continue;
            }
            try {
                pipeline.tick();
                sampleDepth(modeM, trackA);
                if (config.writerDelayMs() > 0) {
                    sleepQuiet(config.writerDelayMs());
                } else {
                    sleepQuiet(1);
                }
            } catch (RuntimeException ex) {
                trackA.exceptions.incrementAndGet();
            }
        }
    }

    private void workerLoop(
            ObservationPipeline pipeline,
            PerfDriverConfig config,
            PerfTrackAMetrics trackA,
            PerfTrackBMetrics trackB,
            CompletenessLedger ledger,
            Set<String> openedTraces,
            AtomicLong requestSeq,
            long deadline,
            long hardDeadline,
            long burstUntil) {
        while (!stopRequested.get()) {
            long now = System.nanoTime();
            if (now >= hardDeadline) {
                requestStop("hard-duration-safety");
                break;
            }
            if (now >= deadline) {
                break;
            }
            long seq = requestSeq.incrementAndGet();
            if (config.maxRequests() > 0 && seq > config.maxRequests()) {
                requestSeq.decrementAndGet();
                break;
            }

            boolean inBurst = burstUntil > 0 && now < burstUntil;
            int repeats = inBurst ? Math.max(1, (int) Math.ceil(config.burstMultiplier())) : 1;
            for (int r = 0; r < repeats && !stopRequested.get(); r++) {
                long id = (r == 0) ? seq : requestSeq.incrementAndGet();
                if (config.maxRequests() > 0 && id > config.maxRequests()) {
                    requestSeq.decrementAndGet();
                    return;
                }
                executeOne(pipeline, config, trackA, trackB, ledger, openedTraces, id);
            }
        }
    }

    private void executeOne(
            ObservationPipeline pipeline,
            PerfDriverConfig config,
            PerfTrackAMetrics trackA,
            PerfTrackBMetrics trackB,
            CompletenessLedger ledger,
            Set<String> openedTraces,
            long seq) {
        trackA.requestsAttempted.incrementAndGet();
        String traceId = "perf-t-" + seq;
        LocalDateTime start = LocalDateTime.of(2026, 12, 4, 19, 30, 0).plusNanos(seq * 1_000_000L);

        if (ledger != null) {
            ledger.open(traceId);
            openedTraces.add(traceId);
            trackB.tracesOpened.incrementAndGet();
        }

        long t0 = System.nanoTime();
        try {
            QueueOfferResult core = pipeline.offerAttributedCore(core(traceId, start));
            if (core.accepted()) {
                trackA.coreAccepted.incrementAndGet();
                if (ledger != null) {
                    ledger.expect(traceId, LedgerEventKind.HEADER, traceId);
                }
            } else {
                trackA.coreRejected.incrementAndGet();
                if (ledger != null) {
                    ledger.markQueueDropped(traceId, "core-" + seq);
                    trackB.simulatedQueueDropMarked.incrementAndGet();
                }
            }

            boolean allDetailsOk = core.accepted();
            for (int m = 0; m < config.modelsPerTrace(); m++) {
                String detailId = "d-m-" + seq + "-" + m;
                if (ledger != null) {
                    ledger.expect(traceId, LedgerEventKind.DETAIL, detailId);
                }
                QueueOfferResult d = pipeline.offerSuccessDetail(
                        model(traceId, detailId, "mc-" + seq + "-" + m, start),
                        ModeMEnvironment.ALWAYS_SAMPLE);
                accountDetail(trackA, trackB, ledger, traceId, detailId, d);
                allDetailsOk &= d.accepted();
            }
            for (int t = 0; t < config.toolsPerTrace(); t++) {
                String detailId = "d-t-" + seq + "-" + t;
                if (ledger != null) {
                    ledger.expect(traceId, LedgerEventKind.DETAIL, detailId);
                }
                QueueOfferResult d = pipeline.offerSuccessDetail(
                        tool(traceId, detailId, "tc-" + seq + "-" + t, start),
                        ModeMEnvironment.ALWAYS_SAMPLE);
                accountDetail(trackA, trackB, ledger, traceId, detailId, d);
                allDetailsOk &= d.accepted();
            }

            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
            if (config.offerTimeoutMs() > 0 && elapsedMs > config.offerTimeoutMs()) {
                trackA.timeouts.incrementAndGet();
                trackA.requestFailed.incrementAndGet();
            } else if (core.accepted() && allDetailsOk) {
                trackA.requestSuccess.incrementAndGet();
            } else {
                trackA.requestFailed.incrementAndGet();
            }

            if (ledger != null && core.accepted()) {
                // Header COMMITTED ≠ 明细 WRITTEN；Ledger 会标 DETAILS_PENDING，模拟 L2 不得误 COMPLETE
                ledger.markHeaderCommitted(traceId);
            }
        } catch (RuntimeException ex) {
            trackA.exceptions.incrementAndGet();
            trackA.requestFailed.incrementAndGet();
        } finally {
            trackA.recordOfferLatency(System.nanoTime() - t0);
        }
    }

    private static void accountDetail(
            PerfTrackAMetrics trackA,
            PerfTrackBMetrics trackB,
            CompletenessLedger ledger,
            String traceId,
            String detailId,
            QueueOfferResult d) {
        if (d.status() == QueueOfferStatus.ACCEPTED) {
            trackA.detailOfferAccepted.incrementAndGet();
        } else if (d.status() == QueueOfferStatus.NOT_SAMPLED) {
            trackA.detailOfferNotSampled.incrementAndGet();
        } else {
            trackA.detailOfferRejected.incrementAndGet();
            if (ledger != null) {
                ledger.markQueueDropped(traceId, detailId);
                trackB.simulatedQueueDropMarked.incrementAndGet();
            }
        }
    }

    private static void backfillSimulatedWrittenEvidence(
            ModeMEnvironment modeM,
            CompletenessLedger ledger,
            PerfTrackBMetrics trackB,
            Set<String> openedTraces) {
        modeM.detailStore().allWritten().forEach(payload -> {
            try {
                if (ledger.isOpen(payload.traceId())) {
                    ledger.evidence(
                            payload.traceId(),
                            LedgerEventKind.DETAIL,
                            payload.detailId(),
                            EvidenceOutcome.SUCCESS);
                    ledger.markDetailResult(
                            payload.traceId(), payload.detailId(), EvidenceOutcome.SUCCESS);
                }
            } catch (RuntimeException ignored) {
                // 模拟轨：忽略迟到/丢失账本
            }
        });

        for (String traceId : openedTraces) {
            try {
                TraceCompletenessView v = ledger.reconcile(traceId);
                switch (v.status()) {
                    case COMPLETE -> trackB.simulatedL2Complete.incrementAndGet();
                    case PARTIAL -> trackB.simulatedL2Partial.incrementAndGet();
                    case UNKNOWN -> trackB.simulatedL2Unknown.incrementAndGet();
                }
            } catch (RuntimeException ex) {
                trackB.simulatedL2Unknown.incrementAndGet();
            }
        }
    }

    private static void sampleDepth(ModeMEnvironment modeM, PerfTrackAMetrics trackA) {
        var k = modeM.pipeline().kernel();
        trackA.observeDepths(
                k.coreQueueDepth(),
                k.sampleQueueDepth(),
                k.keepQueueDepth(),
                k.stagingCount(),
                modeM.pipeline().detailRegistry().size());
    }

    private static void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ObsCoreWriteRequest core(String traceId, LocalDateTime start) {
        return new ObsCoreWriteRequest(
                traceId,
                "exec-" + traceId,
                start,
                start.plusSeconds(1),
                "tenant-perf",
                null,
                "PATIENT",
                null,
                null,
                null,
                null,
                null,
                10L,
                "SUCCESS",
                null,
                null,
                null,
                true,
                null,
                null,
                null,
                true,
                0,
                0,
                null);
    }

    private static ObsModelDetail model(String traceId, String detailId, String modelCallId, LocalDateTime start) {
        return new ObsModelDetail(
                detailId, traceId, start, modelCallId, null, "deepseek", "deepseek-chat", "AGENT_PLANNER",
                1, 2, 3, 5L, "OK", null, null);
    }

    private static ObsToolDetail tool(String traceId, String detailId, String toolCallId, LocalDateTime start) {
        return new ObsToolDetail(
                detailId, traceId, start, toolCallId, null, "getVitalTrends", null, "PATIENT",
                "HEALTH", "READ", "MODEL", 3L, "OK", null, null, 8);
    }

    /** CLI：仅微负载自检；正式压测须授权且显式允许。 */
    public static void main(String[] args) throws Exception {
        if (args.length == 0 || "help".equals(args[0])) {
            System.out.println("""
                    Usage: PerfLoadDriver <S1_NORMAL|...|S7_SHUTDOWN_PENDING> [outputDir]
                    Micro self-check only. Formal load requires authorization.
                    Set HEALIX_PERF_DRIVER_ALLOW=1 to run (still capped by safety valves).
                    """);
            return;
        }
        if (!"1".equals(System.getenv("HEALIX_PERF_DRIVER_ALLOW"))) {
            System.err.println("Refusing to run: set HEALIX_PERF_DRIVER_ALLOW=1 (authorized micro/formal only)");
            System.exit(3);
        }
        PerfScenario scenario = PerfScenario.valueOf(args[0]);
        Path out = args.length > 1 ? Path.of(args[1]) : Path.of("build", "perf-driver-results");
        PerfDriverConfig config = PerfDriverConfig.preset(scenario).outputDir(out).build();
        PerfLoadDriver driver = new PerfLoadDriver();
        PerfRunResult result = driver.run(config);
        Path saved = new PerfRunResultStore().save(result);
        System.out.println("runId=" + result.runId() + " saved=" + saved
                + " trackA.success=" + result.trackA().requestSuccess.get()
                + " trackB.label=" + PerfTrackBMetrics.SIMULATED_LABEL);
    }
}
