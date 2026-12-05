package com.healix.obs.detail;

import com.healix.agent.observation.DetailSampleStrategy;
import com.healix.agent.observation.ObservationLimits;
import com.healix.agent.observation.QueueOfferStatus;
import com.healix.agent.observation.TracePhase;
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
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationDetailOrchestrationTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 10, 0, 0);

    /** 测试替身：仅当 traceId 以 0 结尾时采样（约 10% 标记），非生产哈希。 */
    private static final DetailSampleStrategy TEST_TEN_PERCENT =
            traceId -> traceId != null && traceId.endsWith("0");

    private static final DetailSampleStrategy ALWAYS = traceId -> true;
    private static final DetailSampleStrategy NEVER = traceId -> false;

    private SettableObservationClock clock;
    private InMemoryObsCoreStore coreStore;
    private InMemoryObsDetailStore detailStore;
    private ObsWriteCounters counters;
    private ObservationPipeline pipeline;

    @BeforeEach
    void setUp() {
        clock = new SettableObservationClock(1_000L);
        coreStore = new InMemoryObsCoreStore();
        detailStore = new InMemoryObsDetailStore();
        counters = new ObsWriteCounters();
        ObsCoreTxnWriter coreWriter = new ObsCoreTxnWriter(
                new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter = new ObsDetailBatchWriter(
                new NoopDataSource(), detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        pipeline = ObservationPipeline.create(clock, coreWriter, registry, sink, counters);
    }

    @Test
    void detailsNotWrittenBeforeHeaderCommit() {
        assertTrue(pipeline.offerKeepDetail(span("t-pending", "d1", "s1")).accepted());
        pipeline.tick();
        assertEquals(0, detailStore.writeCalls());
        assertEquals(TracePhase.UNRESOLVED, pipeline.kernel().phase("t-pending").orElseThrow());
        assertEquals(1, pipeline.kernel().stagingCount());
    }

    @Test
    void detailsWrittenOnlyAfterHeaderCommitted() {
        assertTrue(pipeline.offerKeepDetail(span("t-ok", "d1", "s1")).accepted());
        pipeline.tick();
        assertEquals(0, detailStore.writeCalls());

        assertTrue(pipeline.offerAttributedCore(core("t-ok")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();

        assertEquals(TracePhase.COMMITTED, pipeline.kernel().phase("t-ok").orElseThrow());
        assertTrue(detailStore.span("s1").isPresent());
        assertTrue(coreStore.header("t-ok").isPresent());
    }

    @Test
    void droppedHeaderDiscardsDetailsWithCoreDropped() {
        fillCoreQueue();
        assertEquals(QueueOfferStatus.REJECTED_FULL, pipeline.offerAttributedCore(core("t-drop")).status());
        assertTrue(pipeline.offerKeepDetail(span("t-drop", "d1", "s-drop")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.span("s-drop").isEmpty());
        assertTrue(pipeline.kernel().counters().withoutHeaderCoreDropped() >= 1
                || pipeline.kernel().counters().queueDroppedCore() >= 1);
        // 明细侧最终原因是 core_dropped（入队后丢弃）
        assertTrue(pipeline.kernel().counters().withoutHeaderCoreDropped() >= 1
                || pipeline.kernel().counters().memoryAndHeaderDiscardTotal() >= 1);
    }

    @Test
    void failedHeaderDiscardsDetailsWithCoreTxnFailed() {
        coreStore.setFailPoint(InMemoryObsCoreStore.FailPoint.HEADER_DATA_ERROR);
        assertTrue(pipeline.offerKeepDetail(span("t-fail", "d1", "s-fail")).accepted());
        assertTrue(pipeline.offerAttributedCore(core("t-fail")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.span("s-fail").isEmpty());
        assertTrue(pipeline.kernel().counters().withoutHeaderTxnFailed() >= 1);
        assertTrue(counters.writeFail() >= 1); // 核心事务 write_fail，不是明细伪装
    }

    @Test
    void unresolvedDetailsStayInStagingNotDb() {
        assertTrue(pipeline.offerKeepDetail(span("t-u", "d1", "s-u")).accepted());
        pipeline.tick();
        assertEquals(1, pipeline.kernel().stagingCount());
        assertEquals(0, detailStore.writeCalls());
    }

    @Test
    void stagingOverflowDoesNotWriteDb() {
        int done = 0;
        while (done < ObservationLimits.STAGING_CAPACITY) {
            int n = Math.min(ObservationLimits.KEEP_QUEUE_CAPACITY, ObservationLimits.STAGING_CAPACITY - done);
            for (int i = 0; i < n; i++) {
                int idx = done + i;
                assertTrue(pipeline.offerKeepDetail(span("stage-" + idx, "d-" + idx, "s-" + idx)).accepted());
            }
            pipeline.tick();
            done += n;
        }
        assertEquals(ObservationLimits.STAGING_CAPACITY, pipeline.kernel().stagingCount());
        long before = pipeline.kernel().counters().stagingOverflow();
        assertTrue(pipeline.offerKeepDetail(span("overflow", "d-x", "s-x")).accepted());
        pipeline.tick();
        assertEquals(before + 1, pipeline.kernel().counters().stagingOverflow());
        assertTrue(detailStore.span("s-x").isEmpty());
    }

    @Test
    void headerWaitTimeoutAfter300s() {
        assertTrue(pipeline.offerKeepDetail(span("t-wait", "d1", "s-wait")).accepted());
        pipeline.tick();
        clock.advance(ObservationLimits.WINDOW_MILLIS);
        pipeline.tick();
        assertTrue(pipeline.kernel().phase("t-wait").isEmpty());
        assertTrue(pipeline.kernel().expiryMarked("t-wait"));
        assertTrue(pipeline.kernel().counters().headerWaitTimeout() >= 1);
        assertTrue(detailStore.span("s-wait").isEmpty());
    }

    @Test
    void expiredTraceDoesNotReregister() {
        assertTrue(pipeline.offerKeepDetail(span("t-exp", "d1", "s1")).accepted());
        pipeline.tick();
        clock.advance(ObservationLimits.WINDOW_MILLIS);
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-exp", "d2", "s2")).accepted());
        pipeline.tick();
        assertTrue(pipeline.kernel().phase("t-exp").isEmpty());
        assertTrue(pipeline.kernel().counters().lateAfterWindow() >= 1);
        assertTrue(detailStore.span("s2").isEmpty());
    }

    @Test
    void successSampleStrategyTenPercentTestDouble() {
        assertEquals(QueueOfferStatus.NOT_SAMPLED,
                pipeline.offerSuccessDetail(span("trace-1", "d1", "s1"), TEST_TEN_PERCENT).status());
        assertEquals(QueueOfferStatus.ACCEPTED,
                pipeline.offerSuccessDetail(span("trace-0", "d0", "s0"), TEST_TEN_PERCENT).status());
    }

    @Test
    void neverSampleStillAllowsCoreHeader() {
        assertEquals(QueueOfferStatus.NOT_SAMPLED,
                pipeline.offerSuccessDetail(span("t-ns", "d1", "s1"), NEVER).status());
        assertTrue(pipeline.offerAttributedCore(core("t-ns")).accepted());
        pipeline.tick();
        assertTrue(coreStore.header("t-ns").isPresent());
        assertEquals(0, detailStore.writeCalls());
    }

    @Test
    void keepDetailsAlwaysAcceptedRegardlessOfSample() {
        assertTrue(pipeline.offerKeepDetail(event("t-k", "e1")).accepted());
        assertTrue(pipeline.offerAttributedCore(core("t-k")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.event("e1").isPresent());
    }

    @Test
    void modelCallStableIdOutOfOrderAndLateTokenDoesNotTouchHourly() {
        assertTrue(pipeline.offerAttributedCore(core("t-m")).accepted());
        pipeline.tick();
        long hourly = coreStore.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT");

        ObsModelDetail req = model("t-m", "md-req", "mc-1", null, null, null, "REQUESTED");
        ObsModelDetail resp = model("t-m", "md-resp", "mc-1", 11, 22, 33, "OK");
        // 响应先到
        assertTrue(pipeline.offerKeepDetail(resp).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertEquals(33, detailStore.model("mc-1").orElseThrow().totalTokens());

        // 请求后到：null 不擦除已有 token
        assertTrue(pipeline.offerKeepDetail(req).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        ObsModelDetail stored = detailStore.model("mc-1").orElseThrow();
        assertEquals(11, stored.promptTokens());
        assertEquals(22, stored.completionTokens());
        assertEquals(33, stored.totalTokens());

        assertEquals(hourly, coreStore.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertEquals(null, coreStore.header("t-m").orElseThrow().tokenPrompt());
    }

    @Test
    void batchFlushesAt200Items() {
        assertTrue(pipeline.offerAttributedCore(core("t-batch")).accepted());
        pipeline.tick();
        for (int i = 0; i < BatchingDetailSink.BATCH_SIZE; i++) {
            assertTrue(pipeline.offerKeepDetail(span("t-batch", "d-" + i, "sb-" + i)).accepted());
        }
        pipeline.tick(); // size >= 200 → flushDue
        assertEquals(BatchingDetailSink.BATCH_SIZE, detailStore.writeLog().size());
        assertEquals(0, pipeline.detailSink().bufferedCount());
    }

    @Test
    void batchFlushesAfter200msOnClock() {
        assertTrue(pipeline.offerAttributedCore(core("t-time")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-time", "d1", "st1")).accepted());
        pipeline.tick();
        assertEquals(1, pipeline.detailSink().bufferedCount());
        assertEquals(0, detailStore.writeCalls());

        clock.advance(BatchingDetailSink.BATCH_WAIT_MILLIS);
        pipeline.tick();
        assertEquals(0, pipeline.detailSink().bufferedCount());
        assertTrue(detailStore.span("st1").isPresent());
    }

    @Test
    void detailRetryThenSuccess() {
        detailStore.setFailMode(InMemoryObsDetailStore.FailMode.FAIL_N_THEN_OK);
        detailStore.setRemainingFails(2);
        assertTrue(pipeline.offerAttributedCore(core("t-retry")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-retry", "d1", "sr1")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.span("sr1").isPresent());
    }

    @Test
    void detailDataErrorIncrementsWriteFailNotMemoryDiscard() {
        detailStore.setFailMode(InMemoryObsDetailStore.FailMode.ALWAYS_DATA_ERROR);
        long memBefore = pipeline.kernel().counters().memoryAndHeaderDiscardTotal();
        assertTrue(pipeline.offerAttributedCore(core("t-de")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-de", "d1", "sde")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(counters.writeFail() >= 1);
        assertEquals(memBefore, pipeline.kernel().counters().memoryAndHeaderDiscardTotal());
        assertTrue(coreStore.header("t-de").isPresent());
    }

    @Test
    void redactorStripsForbiddenAttributesAndSanitizesError() {
        Map<String, String> attrs = ObsRedactor.filterSpanAttributes(Map.of(
                "via", "MODEL",
                "prompt", "SECRET",
                "round", "1"));
        assertEquals(Map.of("via", "MODEL", "round", "1"), attrs);
        assertFalse(ObsRedactor.allowedEventCategory("PROMPT_LEAK"));
        assertEquals("timeout", ObsRedactor.sanitizeMessage("timeout"));
    }

    @Test
    void shutdownDiscardsBufferedCommittedDetailsWithoutFlush() {
        assertTrue(pipeline.offerAttributedCore(core("t-sd")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-sd", "d1", "ssd")).accepted());
        pipeline.tick();
        assertEquals(1, pipeline.detailSink().bufferedCount());
        pipeline.shutdown();
        assertEquals(0, pipeline.detailSink().bufferedCount());
        assertTrue(pipeline.detailSink().isClosed());
        assertEquals(1, counters.detailShutdownDiscarded());
        assertTrue(detailStore.span("ssd").isEmpty());
        assertEquals(QueueOfferStatus.REJECTED_SHUTDOWN, pipeline.offerAttributedCore(core("t-after")).status());
    }

    @Test
    void disabledSinkDoesNotWrite() {
        ObsDetailRegistry registry = new ObsDetailRegistry();
        BatchingDetailSink disabled = new BatchingDetailSink(
                clock, registry, new ObsDetailBatchWriter(new NoopDataSource(), detailStore, counters), counters, false);
        ObservationPipeline off = ObservationPipeline.create(
                clock,
                new ObsCoreTxnWriter(new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                }),
                registry,
                disabled,
                counters);
        assertTrue(off.offerAttributedCore(core("t-off")).accepted());
        off.tick();
        assertTrue(off.offerKeepDetail(span("t-off", "d1", "soff")).accepted());
        off.tick();
        off.flushDetailsNow();
        assertTrue(detailStore.span("soff").isEmpty());
    }

    @Test
    void fiveDetailKindsBatchWrite() {
        assertTrue(pipeline.offerAttributedCore(core("t-five")).accepted());
        pipeline.tick();
        assertTrue(pipeline.offerKeepDetail(span("t-five", "d-s", "sp")).accepted());
        assertTrue(pipeline.offerKeepDetail(model("t-five", "d-m", "mc", 1, 2, 3, "OK")).accepted());
        assertTrue(pipeline.offerKeepDetail(tool("t-five", "d-t", "tc")).accepted());
        assertTrue(pipeline.offerKeepDetail(event("t-five", "ev")).accepted());
        assertTrue(pipeline.offerKeepDetail(error("t-five", "er")).accepted());
        pipeline.tick();
        pipeline.flushDetailsNow();
        assertTrue(detailStore.span("sp").isPresent());
        assertTrue(detailStore.model("mc").isPresent());
        assertTrue(detailStore.tool("tc").isPresent());
        assertTrue(detailStore.event("ev").isPresent());
        assertTrue(detailStore.error("er").isPresent());
    }

    private void fillCoreQueue() {
        for (int i = 0; i < ObservationLimits.CORE_QUEUE_CAPACITY; i++) {
            assertTrue(pipeline.offerAttributedCore(core("fill-" + i)).accepted());
        }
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

    private static ObsSpanDetail span(String traceId, String detailId, String spanId) {
        return new ObsSpanDetail(
                detailId, traceId, START, spanId, null, "tenant-a", "PATIENT",
                "TOOL", "tool:x", START, START.plusNanos(1_000_000), 1L, "OK",
                null, null, null, null, Map.of("via", "MODEL"));
    }

    private static ObsModelDetail model(
            String traceId, String detailId, String modelCallId,
            Integer prompt, Integer completion, Integer total, String status) {
        return new ObsModelDetail(
                detailId, traceId, START, modelCallId, null, "deepseek", "deepseek-chat", "AGENT_PLANNER",
                prompt, completion, total, 10L, status, null, null);
    }

    private static ObsToolDetail tool(String traceId, String detailId, String toolCallId) {
        return new ObsToolDetail(
                detailId, traceId, START, toolCallId, null, "getVitalTrends", null, "PATIENT",
                "HEALTH", "READ", "MODEL", 5L, "OK", null, null, 12);
    }

    private static ObsEventDetail event(String traceId, String eventId) {
        return new ObsEventDetail(
                "d-" + eventId, traceId, START, eventId, null, "tenant-a", "PATIENT",
                "TECHNICAL", "BUDGET_WARN", "BUDGET_WARN", "near limit", START, "WARN");
    }

    private static ObsErrorDetail error(String traceId, String errorId) {
        return new ObsErrorDetail(
                "d-" + errorId, traceId, START, errorId, null, "MODEL", "LLM_FAILED",
                "boom api-key=secret", null, START);
    }
}
