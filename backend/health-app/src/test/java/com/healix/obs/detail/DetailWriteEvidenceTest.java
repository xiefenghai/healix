package com.healix.obs.detail;

import com.healix.agent.observation.fulltrace.EvidenceOutcome;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.ObsCoreWriteRequest;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.attribution.TenantAttributionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** C2：Writer 逐条 Evidence；一批多 Trace；一 Trace 多批。 */
class DetailWriteEvidenceTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 14, 0);

    private ObservationPipeline pipeline;
    private List<DetailWriteResult> captured;

    @BeforeEach
    void setUp() {
        SettableObservationClock clock = new SettableObservationClock(1_000L);
        InMemoryObsCoreStore coreStore = new InMemoryObsCoreStore();
        InMemoryObsDetailStore detailStore = new InMemoryObsDetailStore();
        ObsWriteCounters counters = new ObsWriteCounters();
        ObsCoreTxnWriter coreWriter =
                new ObsCoreTxnWriter(new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter =
                new ObsDetailBatchWriter(new NoopDataSource(), detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        captured = new ArrayList<>();
        sink.setEvidenceListener(captured::addAll);
        PendingCoreTxnHandler handler =
                new PendingCoreTxnHandler(coreWriter, TenantAttributionService.withoutMembershipLookup());
        pipeline = new ObservationPipeline(clock, handler, registry, sink, counters);
    }

    @Test
    void singleBatchMultipleTracesEmitsPerDetailResults() {
        assertTrue(pipeline.offerKeepDetail(span("t1", "d1", "s1")).accepted());
        assertTrue(pipeline.offerKeepDetail(span("t2", "d2", "s2")).accepted());
        assertTrue(pipeline.offerAttributedCore(core("t1")).accepted());
        assertTrue(pipeline.offerAttributedCore(core("t2")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();

        assertEquals(2, captured.size());
        assertTrue(captured.stream().anyMatch(r -> r.traceId().equals("t1") && r.detailId().equals("d1")
                && r.outcome() == EvidenceOutcome.SUCCESS));
        assertTrue(captured.stream().anyMatch(r -> r.traceId().equals("t2") && r.detailId().equals("d2")
                && r.outcome() == EvidenceOutcome.SUCCESS));
    }

    @Test
    void singleTraceAcrossBatches() {
        assertTrue(pipeline.offerAttributedCore(core("t-multi")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-multi", "d1", "s1")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(pipeline.offerKeepDetail(span("t-multi", "d2", "s2")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();

        assertEquals(2, captured.size());
        assertEquals("t-multi", captured.get(0).traceId());
        assertEquals("t-multi", captured.get(1).traceId());
        assertTrue(captured.stream().allMatch(r -> r.outcome() == EvidenceOutcome.SUCCESS));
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
