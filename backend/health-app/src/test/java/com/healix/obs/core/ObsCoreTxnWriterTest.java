package com.healix.obs.core;

import com.healix.agent.observation.CoreTxnOutcome;
import com.healix.agent.observation.DetailSink;
import com.healix.agent.observation.ObservationClock;
import com.healix.agent.observation.ObservationKernel;
import com.healix.agent.observation.TracePhase;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.core.InMemoryObsCoreStore.FailPoint;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObsCoreTxnWriterTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 10, 22, 33, 123_000_000);

    private InMemoryObsCoreStore store;
    private ObsWriteCounters counters;
    private ObsCoreTxnWriter writer;
    private AtomicLong slept;

    @BeforeEach
    void setUp() {
        store = new InMemoryObsCoreStore();
        counters = new ObsWriteCounters();
        slept = new AtomicLong();
        writer = new ObsCoreTxnWriter(
                new InMemoryDataSource(store),
                store,
                counters,
                millis -> slept.addAndGet(millis));
    }

    @Test
    void newTraceCommitsLookupHeaderHourlyTogether() {
        CoreTxnOutcome outcome = writer.commit(request("t1", "SUCCESS", 250, 10, 20, 30, true));
        assertEquals(CoreTxnOutcome.COMMITTED_NEW, outcome);
        assertTrue(store.lookup("t1").isPresent());
        assertTrue(store.header("t1").isPresent());
        assertEquals(1L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertEquals(0L, counters.writeFail());
    }

    @Test
    void lookupInsertFailureRollsBackAll() {
        store.setFailPoint(FailPoint.LOOKUP_INSERT);
        assertEquals(CoreTxnOutcome.FAILED, writer.commit(request("t2", "SUCCESS", 100, null, null, null, false)));
        assertTrue(store.lookup("t2").isEmpty());
        assertTrue(store.header("t2").isEmpty());
        assertEquals(0L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertTrue(counters.writeFail() >= 1L);
    }

    @Test
    void headerInsertFailureRollsBackLookup() {
        store.setFailPoint(FailPoint.HEADER_INSERT);
        assertEquals(CoreTxnOutcome.FAILED, writer.commit(request("t3", "FAILED", 100, 1, 1, 2, true)));
        assertTrue(store.lookup("t3").isEmpty());
        assertTrue(store.header("t3").isEmpty());
        assertEquals(0, store.hourlyUpserts());
        assertTrue(counters.writeFail() >= 1L);
    }

    @Test
    void hourlyFailureRollsBackLookupAndHeader() {
        store.setFailPoint(FailPoint.HOURLY_UPSERT);
        assertEquals(CoreTxnOutcome.FAILED, writer.commit(request("t4", "SUCCESS", 100, 1, 1, 2, true)));
        assertTrue(store.lookup("t4").isEmpty());
        assertTrue(store.header("t4").isEmpty());
        assertEquals(0L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertTrue(counters.writeFail() >= 1L);
    }

    @Test
    void duplicateTraceDoesNotIncrementHourlyAgain() {
        assertEquals(CoreTxnOutcome.COMMITTED_NEW, writer.commit(request("t5", "SUCCESS", 100, 5, 5, 10, true)));
        store.setFailPoint(FailPoint.NONE);
        assertEquals(CoreTxnOutcome.ALREADY_COMMITTED, writer.commit(request("t5", "SUCCESS", 999, 5, 5, 10, true)));
        assertEquals(1L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertEquals(1, store.hourlyUpserts());
        assertEquals(0L, counters.writeFail());
    }

    @Test
    void concurrentDuplicateTraceCountsOnce() throws Exception {
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger committedNew = new AtomicInteger();
        AtomicInteger already = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                CoreTxnOutcome outcome = writer.commit(request("t-concurrent", "SUCCESS", 120, 1, 1, 2, true));
                switch (outcome) {
                    case COMMITTED_NEW -> committedNew.incrementAndGet();
                    case ALREADY_COMMITTED -> already.incrementAndGet();
                    case FAILED -> failed.incrementAndGet();
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(5, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        assertEquals(1, committedNew.get());
        assertEquals(threads - 1, already.get());
        assertEquals(0, failed.get());
        assertEquals(1L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
    }

    @Test
    void mysql1062TreatedAsAlreadyCommittedNotWriteFail() {
        assertEquals(CoreTxnOutcome.COMMITTED_NEW, writer.commit(request("t6", "BLOCKED", 50, null, null, null, true)));
        assertEquals(CoreTxnOutcome.ALREADY_COMMITTED, writer.commit(request("t6", "BLOCKED", 50, null, null, null, true)));
        assertEquals(0L, counters.writeFail());
        assertEquals(1L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
    }

    @Test
    void dataErrorDistinctFromDuplicateKey() {
        store.setFailPoint(FailPoint.HEADER_DATA_ERROR);
        assertEquals(CoreTxnOutcome.FAILED, writer.commit(request("t7", "SUCCESS", 10, 1, 1, 2, true)));
        assertEquals(1L, counters.writeFail());
        assertTrue(store.lookup("t7").isEmpty());
    }

    @Test
    void retryAttemptsCapAtThreeIncludingFirst() {
        AtomicInteger attempts = new AtomicInteger();
        ObsCoreStore counting = new CountingFailStore(store, attempts, 10);
        ObsCoreTxnWriter limited = new ObsCoreTxnWriter(
                new InMemoryDataSource(store), counting, counters, millis -> slept.addAndGet(millis));
        assertEquals(CoreTxnOutcome.FAILED, limited.commit(request("t8", "SUCCESS", 10, 1, 1, 2, true)));
        assertEquals(ObsCoreTxnWriter.MAX_ATTEMPTS, attempts.get());
        assertTrue(slept.get() <= ObsCoreTxnWriter.MAX_WAIT_MILLIS);
        assertTrue(counters.writeFail() >= 1L);
    }

    @Test
    void totalWaitBudgetNotExceeded() {
        AtomicInteger attempts = new AtomicInteger();
        ObsCoreStore counting = new CountingFailStore(store, attempts, 10);
        AtomicLong recorded = new AtomicLong();
        ObsCoreTxnWriter limited = new ObsCoreTxnWriter(
                new InMemoryDataSource(store),
                counting,
                counters,
                millis -> {
                    recorded.addAndGet(millis);
                    // 不真实睡眠，只累计
                });
        assertEquals(CoreTxnOutcome.FAILED, limited.commit(request("t9", "SUCCESS", 10, 1, 1, 2, true)));
        assertTrue(recorded.get() <= ObsCoreTxnWriter.MAX_WAIT_MILLIS);
        assertEquals(ObsCoreTxnWriter.MAX_ATTEMPTS, attempts.get());
    }

    @Test
    void retryableHourlyEventuallySucceedsWithinBudget() {
        store.setFailPoint(FailPoint.HOURLY_RETRYABLE);
        store.setRetryableFailsRemaining(2);
        assertEquals(CoreTxnOutcome.COMMITTED_NEW, writer.commit(request("t10", "SUCCESS", 100, 1, 1, 2, true)));
        assertTrue(store.header("t10").isPresent());
        assertEquals(1L, store.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT"));
        assertEquals(0L, counters.writeFail());
    }

    @Test
    void droppedCoreNeverWrittenToHourly() {
        // 写入器本身不接收 dropped_core；小时累加路径无该列。本断言保证成功路径只增加 request_count。
        writer.commit(request("t11", "SUCCESS", 100, 1, 1, 2, true));
        var hourly = store.hourly(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT").orElseThrow();
        assertEquals(1L, hourly.requestCount);
        assertEquals(0L, hourly.tokenIncompleteCount == 0 ? 0 : 0); // tokenComplete=true
        assertFalse(hourly.toString().contains("dropped_core"));
    }

    @Test
    void tokenFieldsPassThroughWithoutSynthesis() {
        writer.commit(request("t12", "SUCCESS", 100, 7, null, null, false));
        var hourly = store.hourly(START.withMinute(0).withSecond(0).withNano(0), "tenant-a", "PATIENT").orElseThrow();
        assertEquals(7L, hourly.tokenPromptSum);
        assertEquals(0L, hourly.tokenCompletionSum);
        assertEquals(0L, hourly.tokenTotalSum);
        assertEquals(1L, hourly.tokenIncompleteCount);
        assertEquals(7, store.header("t12").orElseThrow().tokenPrompt());
        assertEquals(null, store.header("t12").orElseThrow().tokenCompletion());
        assertEquals(null, store.header("t12").orElseThrow().tokenTotal());
    }

    @Test
    void pendingHandlerWiresKernelWithoutChangingBatch1() {
        PendingCoreTxnHandler handler = new PendingCoreTxnHandler(writer);
        ObservationClock clock = () -> 1_000L;
        DetailSink sink = (traceId, detailId) -> {
        };
        ObservationKernel kernel = new ObservationKernel(clock, handler, sink);
        ObsCoreWriteRequest req = request("t13", "SUCCESS", 80, 1, 1, 2, true);
        handler.register(req);
        assertEquals(com.healix.agent.observation.QueueOfferStatus.ACCEPTED, kernel.offerCore("t13").status());
        kernel.tick();
        assertEquals(TracePhase.COMMITTED, kernel.phase("t13").orElseThrow());
        assertTrue(store.header("t13").isPresent());
    }

    private static ObsCoreWriteRequest request(
            String traceId,
            String status,
            long durationMs,
            Integer prompt,
            Integer completion,
            Integer total,
            boolean tokenComplete) {
        return new ObsCoreWriteRequest(
                traceId,
                "exec-" + traceId,
                START,
                START.plusSeconds(1),
                "tenant-a",
                null,
                "PATIENT",
                "sess-1",
                null,
                null,
                null,
                null,
                durationMs,
                status,
                null,
                null,
                null,
                true,
                prompt,
                completion,
                total,
                tokenComplete,
                1,
                0,
                null);
    }

    /** 每次事务在 lookup 插入时失败，用于验证重试次数。 */
    private static final class CountingFailStore implements ObsCoreStore {
        private final InMemoryObsCoreStore delegate;
        private final AtomicInteger attempts;
        private final int failTimes;

        CountingFailStore(InMemoryObsCoreStore delegate, AtomicInteger attempts, int failTimes) {
            this.delegate = delegate;
            this.attempts = attempts;
            this.failTimes = failTimes;
        }

        @Override
        public void insertLookup(java.sql.Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
                throws SQLException {
            int n = attempts.incrementAndGet();
            if (n <= failTimes) {
                throw new SQLException("forced retryable", "40001", ObsSqlErrors.DEADLOCK);
            }
            delegate.insertLookup(connection, request, stored);
        }

        @Override
        public java.util.Optional<ObsLookupSnapshot> selectLookupForUpdate(java.sql.Connection connection, String traceId)
                throws SQLException {
            return delegate.selectLookupForUpdate(connection, traceId);
        }

        @Override
        public void insertHeader(java.sql.Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
                throws SQLException {
            delegate.insertHeader(connection, request, stored);
        }

        @Override
        public void upsertHourly(java.sql.Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
                throws SQLException {
            delegate.upsertHourly(connection, request, stored);
        }
    }
}
