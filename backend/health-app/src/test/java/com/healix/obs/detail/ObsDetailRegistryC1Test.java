package com.healix.obs.detail;

import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.agent.observation.ObservationLimits;
import com.healix.agent.observation.QueueOfferStatus;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.ObsCoreWriteRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C1 Registry 生命周期：幂等 clear、ACCEPTED 禁 clear、take 竞争不伪造 WRITTEN、迟到不复活、终态路径。
 */
class ObsDetailRegistryC1Test {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 12, 0, 0);
    private static final DetailSampleStrategy ALWAYS = traceId -> true;
    private static final DetailSampleStrategy NEVER = traceId -> false;

    private ObsDetailRegistry registry;
    private SettableObservationClock clock;
    private InMemoryObsCoreStore coreStore;
    private InMemoryObsDetailStore detailStore;
    private ObsWriteCounters counters;
    private ObservationPipeline pipeline;

    @BeforeEach
    void setUp() {
        registry = new ObsDetailRegistry();
        clock = new SettableObservationClock(1_000L);
        coreStore = new InMemoryObsCoreStore();
        detailStore = new InMemoryObsDetailStore();
        counters = new ObsWriteCounters();
        ObsCoreTxnWriter coreWriter =
                new ObsCoreTxnWriter(new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailBatchWriter detailWriter =
                new ObsDetailBatchWriter(new NoopDataSource(), detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        pipeline = ObservationPipeline.create(clock, coreWriter, registry, sink, counters);
    }

    @Test
    void clearIsIdempotentAndByDetailIdOnly() {
        ObsSpanDetail a = span("t1", "d1", "s1");
        ObsSpanDetail b = span("t1", "d2", "s2");
        assertEquals(ObsDetailRegistry.RegisterOutcome.REGISTERED, registry.register(a));
        assertEquals(ObsDetailRegistry.RegisterOutcome.REGISTERED, registry.register(b));
        assertEquals(ObsDetailRegistry.ClearOutcome.CLEARED, registry.clear("d1"));
        assertEquals(ObsDetailRegistry.ClearOutcome.IDEMPOTENT, registry.clear("d1"));
        assertEquals(ObsDetailRegistry.ClearOutcome.IDEMPOTENT, registry.clear("d1"));
        assertTrue(registry.isTerminal("d1"));
        assertEquals(ObsDetailRegistry.Phase.PENDING, registry.phase("d2").orElseThrow());
        assertEquals(1, registry.size());
    }

    @Test
    void acceptedForbidsClear() {
        ObsSpanDetail a = span("t1", "d-acc", "s1");
        assertEquals(ObsDetailRegistry.RegisterOutcome.REGISTERED, registry.register(a));
        assertTrue(registry.markAccepted("d-acc"));
        assertEquals(ObsDetailRegistry.ClearOutcome.FORBIDDEN_ACCEPTED, registry.clear("d-acc"));
        assertEquals(ObsDetailRegistry.Phase.ACCEPTED, registry.phase("d-acc").orElseThrow());
        assertTrue(registry.take("d-acc").isPresent());
        assertTrue(registry.isTerminal("d-acc"));
    }

    @Test
    void takeClearRaceDoesNotForgeWrittenPayload() throws Exception {
        ObsSpanDetail a = span("t1", "d-race", "s1");
        registry.register(a);
        registry.markAccepted("d-race");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        AtomicInteger takes = new AtomicInteger();
        List<Callable<Void>> tasks = List.of(
                () -> {
                    if (registry.take("d-race").isPresent()) {
                        takes.incrementAndGet();
                    }
                    return null;
                },
                () -> {
                    registry.abandon("d-race");
                    return null;
                });
        List<Future<Void>> futures = pool.invokeAll(tasks);
        for (Future<Void> f : futures) {
            f.get();
        }
        pool.shutdownNow();

        // 至多一次拿到载荷；随后必为空——不得「编造」第二份 WRITTEN 载荷
        assertTrue(takes.get() <= 1);
        assertTrue(registry.take("d-race").isEmpty());
        assertTrue(registry.isTerminal("d-race"));
    }

    @Test
    void lateRegisterAfterClearRejectedNoRevive() {
        ObsSpanDetail first = span("t1", "d-late", "s1");
        registry.register(first);
        registry.clear("d-late");
        ObsSpanDetail revive = span("t1", "d-late", "s2");
        assertEquals(ObsDetailRegistry.RegisterOutcome.REJECTED_TERMINAL, registry.register(revive));
        assertTrue(registry.peek("d-late").isEmpty());
        assertEquals(
                QueueOfferStatus.NOT_SAMPLED,
                pipeline.offerSuccessDetail(revive, ALWAYS).status());
        assertEquals(0, registry.size());
    }

    @Test
    void notSampledClearsRegistry() {
        ObsSpanDetail d = span("t-ns", "d-ns", "sns");
        assertEquals(QueueOfferStatus.NOT_SAMPLED, pipeline.offerSuccessDetail(d, NEVER).status());
        assertTrue(registry.isTerminal("d-ns"));
        assertEquals(0, registry.size());
    }

    @Test
    void sampleQueueFullClearsRegistry() {
        for (int i = 0; i < ObservationLimits.SAMPLE_QUEUE_CAPACITY; i++) {
            assertTrue(pipeline.offerSuccessDetail(span("s" + i, "df-" + i, "sf-" + i), ALWAYS).accepted());
        }
        ObsSpanDetail overflow = span("s-extra", "d-full", "s-full");
        assertEquals(QueueOfferStatus.REJECTED_FULL, pipeline.offerSuccessDetail(overflow, ALWAYS).status());
        assertTrue(registry.isTerminal("d-full"));
        assertFalse(registry.phase("d-full").orElseThrow() == ObsDetailRegistry.Phase.PENDING);
    }

    @Test
    void shutdownDiscardsQueuedDetailsAndAbandonsRegistry() {
        assertTrue(pipeline.offerSuccessDetail(span("t-sd", "d-sd", "ssd"), ALWAYS).accepted());
        assertEquals(ObsDetailRegistry.Phase.ACCEPTED, registry.phase("d-sd").orElseThrow());
        pipeline.shutdown();
        assertTrue(registry.isTerminal("d-sd"));
        assertEquals(0, registry.size());
        assertTrue(registry.take("d-sd").isEmpty());
        // 再 register 同 id 不得复活
        assertEquals(
                ObsDetailRegistry.RegisterOutcome.REJECTED_TERMINAL,
                registry.register(span("t-sd", "d-sd", "ssd2")));
    }

    @Test
    void acceptedPathTakeWritesWithoutClear() {
        assertTrue(pipeline.offerKeepDetail(span("t-ok", "d-ok", "sok")).accepted());
        assertEquals(ObsDetailRegistry.Phase.ACCEPTED, registry.phase("d-ok").orElseThrow());
        assertEquals(
                ObsDetailRegistry.ClearOutcome.FORBIDDEN_ACCEPTED, registry.clear("d-ok"));
        assertTrue(pipeline.offerAttributedCore(core("t-ok")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.span("sok").isPresent());
        assertTrue(registry.isTerminal("d-ok"));
    }

    @Test
    void registryHasNoWriteUncertainOrSuccessPhase() {
        // 契约：Registry 终态仅为 TERMINAL，不建模 WRITE_UNCERTAIN / WRITTEN
        for (ObsDetailRegistry.Phase p : ObsDetailRegistry.Phase.values()) {
            assertFalse(p.name().contains("UNCERTAIN"));
            assertFalse(p.name().contains("WRITTEN"));
            assertFalse(p.name().equals("SUCCESS"));
        }
    }

    @Test
    void concurrentClearIdempotent() throws Exception {
        registry.register(span("t", "d-c", "sc"));
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<ObsDetailRegistry.ClearOutcome>> futures = new ArrayList<>();
        for (int i = 0; i < 32; i++) {
            futures.add(pool.submit(() -> registry.clear("d-c")));
        }
        int cleared = 0;
        int idempotent = 0;
        for (Future<ObsDetailRegistry.ClearOutcome> f : futures) {
            ObsDetailRegistry.ClearOutcome o = f.get();
            if (o == ObsDetailRegistry.ClearOutcome.CLEARED) {
                cleared++;
            } else if (o == ObsDetailRegistry.ClearOutcome.IDEMPOTENT) {
                idempotent++;
            }
        }
        pool.shutdownNow();
        assertEquals(1, cleared);
        assertEquals(31, idempotent);
        assertTrue(registry.isTerminal("d-c"));
    }

    private static ObsSpanDetail span(String traceId, String detailId, String spanId) {
        return new ObsSpanDetail(
                detailId,
                traceId,
                START,
                spanId,
                null,
                "tenant-a",
                "PATIENT",
                "TOOL",
                "tool:x",
                START,
                START.plusNanos(1_000_000),
                1L,
                "OK",
                null,
                null,
                null,
                null,
                Map.of("via", "MODEL"));
    }

    private static ObsCoreWriteRequest core(String traceId) {
        return new ObsCoreWriteRequest(
                traceId,
                "exec-" + traceId,
                START,
                START.plusSeconds(1),
                "tenant-a",
                null,
                "PATIENT",
                null,
                null,
                null,
                null,
                null,
                100L,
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
}
