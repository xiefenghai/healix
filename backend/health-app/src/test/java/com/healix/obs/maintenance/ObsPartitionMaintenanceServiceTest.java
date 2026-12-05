package com.healix.obs.maintenance;

import com.healix.core.job.catalog.JobCatalog;
import com.healix.core.job.handler.JobContext;
import com.healix.core.job.handler.JobResult;
import com.healix.obs.ObservationWriteSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** JDBC Stub + 服务层 / Handler 测试。非真实 MySQL DDL。 */
class ObsPartitionMaintenanceServiceTest {

    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");

    private InMemoryObsPartitionStore store;
    private Clock ensureClock;
    private ObsPartitionEnsureService ensureService;

    @BeforeEach
    void setUp() {
        store = new InMemoryObsPartitionStore();
        ensureClock = fixed(2026, 12, 4, 10, 0);
        ensureService = new ObsPartitionEnsureService(store, ensureClock);
    }

    @Test
    void ensureIsIdempotentWhenAlreadyCovered() {
        store.seedAllTables(
                YearMonth.of(2026, 12),
                YearMonth.of(2027, 1),
                YearMonth.of(2027, 2),
                YearMonth.of(2027, 3));
        var r1 = ensureService.ensureAll();
        var r2 = ensureService.ensureAll();
        assertEquals(0, r1.added());
        assertEquals(0, r2.added());
        assertTrue(r1.ok());
        assertTrue(r2.ok());
        assertEquals(0, store.addCalls());
    }

    @Test
    void ensureFillsMissingAcrossAllPartitionTables() {
        store.seedAllTables(YearMonth.of(2026, 12));
        var result = ensureService.ensureAll();
        assertTrue(result.ok());
        assertEquals(7 * 3, result.added());
        for (ObsPartitionTable t : ObsPartitionTable.values()) {
            Set<String> names = store.listPartitionNames(t);
            assertTrue(names.contains("p202612"));
            assertTrue(names.contains("p202701"));
            assertTrue(names.contains("p202702"));
            assertTrue(names.contains("p202703"));
            assertFalse(names.contains("MAXVALUE"));
        }
    }

    @Test
    void ensureRecordsPerTableFailureWithoutAbortingOthers() {
        for (ObsPartitionTable t : ObsPartitionTable.values()) {
            if (t != ObsPartitionTable.OBS_AGENT_TRACE) {
                store.seed(
                        t,
                        YearMonth.of(2026, 12),
                        YearMonth.of(2027, 1),
                        YearMonth.of(2027, 2),
                        YearMonth.of(2027, 3));
            } else {
                store.seed(t, YearMonth.of(2026, 12));
            }
        }
        store.failNextAdd();
        var result = ensureService.ensureAll();
        assertFalse(result.ok());
        assertEquals(1, result.failures().size());
        assertEquals("obs_agent_trace", result.failures().get(0).get("table"));
        assertTrue(result.added() >= 0);
    }

    @Test
    void purgeDoesNotDropIncompleteOrCurrentMonth() {
        Clock purgeClock = fixed(2027, 1, 30, 12, 0);
        store.seedAllTables(YearMonth.of(2026, 12), YearMonth.of(2027, 1));
        var purge = new ObsPartitionPurgeService(store, purgeClock).purgeAll();
        assertTrue(purge.ok());
        assertEquals(0, purge.partitionsDropped());
        assertTrue(store.listPartitionNames(ObsPartitionTable.OBS_AGENT_TRACE).contains("p202612"));
    }

    @Test
    void purgeDropsRawThenLookupAtThreshold() {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12), YearMonth.of(2027, 1));
        store.addLookup("t-old", LocalDateTime.of(2026, 12, 15, 10, 0));
        store.addLookup("t-keep", LocalDateTime.of(2027, 1, 2, 0, 0));
        var purge = new ObsPartitionPurgeService(store, purgeClock).purgeAll();
        assertTrue(purge.ok());
        assertFalse(store.listPartitionNames(ObsPartitionTable.OBS_AGENT_TRACE).contains("p202612"));
        assertTrue(store.listPartitionNames(ObsPartitionTable.OBS_AGENT_TRACE).contains("p202701"));
        assertEquals(1, purge.lookupRowsDeleted());
        assertEquals(1, store.lookups().size());
        assertEquals("t-keep", store.lookups().get(0).traceId());
        assertTrue(store.lookupDeleteCalls() >= 1);
        assertTrue(store.ddlLog().stream().anyMatch(s -> s.startsWith("DROP obs_agent_trace p202612")));
    }

    @Test
    void purgeSkipsLookupWhenDropFails() {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12));
        store.addLookup("t-old", LocalDateTime.of(2026, 12, 1, 0, 0));
        store.failNextDrop();
        var purge = new ObsPartitionPurgeService(store, purgeClock).purgeAll();
        assertFalse(purge.ok());
        assertEquals(0, purge.lookupRowsDeleted());
        assertEquals(1, store.lookups().size());
        assertTrue(purge.actions().stream()
                .anyMatch(a -> "LOOKUP_SKIPPED_AFTER_DROP_FAILURE".equals(a.get("action"))));
    }

    @Test
    void purgeLookupFailureIsNotSuccess() {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12));
        store.addLookup("t-old", LocalDateTime.of(2026, 12, 1, 0, 0));
        store.failNextLookupDelete();
        var purge = new ObsPartitionPurgeService(store, purgeClock).purgeAll();
        assertFalse(purge.ok());
        assertTrue(purge.failures().stream().anyMatch(f -> "obs_trace_lookup".equals(f.get("table"))));
    }

    @Test
    void purgeIdempotentWhenPartitionAlreadyGone() {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12));
        assertTrue(new ObsPartitionPurgeService(store, purgeClock).purgeAll().ok());
        int dropsAfterFirst = store.dropCalls();
        var second = new ObsPartitionPurgeService(store, purgeClock).purgeAll();
        assertTrue(second.ok());
        assertEquals(0, second.partitionsDropped());
        assertTrue(store.dropCalls() >= dropsAfterFirst);
    }

    @Test
    void hourlyPurgeUses180DayThreshold() {
        Clock before = fixed(2027, 6, 29, 12, 0);
        store.seed(ObsPartitionTable.OBS_TRACE_HOURLY, YearMonth.of(2026, 12));
        assertEquals(0, new ObsPartitionPurgeService(store, before).purgeAll().partitionsDropped());
        Clock at = fixed(2027, 6, 30, 0, 0);
        var r = new ObsPartitionPurgeService(store, at).purgeAll();
        assertTrue(r.ok());
        assertEquals(1, r.partitionsDropped());
        assertTrue(store.listPartitionNames(ObsPartitionTable.OBS_TRACE_HOURLY).isEmpty());
    }

    @Test
    void concurrentPurgeDoesNotDoubleDropSamePartition() throws Exception {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12));
        ExecutorService pool = Executors.newFixedThreadPool(4);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<?>[] futures = new Future<?>[4];
            for (int i = 0; i < 4; i++) {
                futures[i] = pool.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    new ObsPartitionPurgeService(store, purgeClock).purgeAll();
                    return null;
                });
            }
            start.countDown();
            for (Future<?> f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
        assertFalse(store.listPartitionNames(ObsPartitionTable.OBS_AGENT_TRACE).contains("p202612"));
        long dropTrace = store.ddlLog().stream().filter(s -> s.equals("DROP obs_agent_trace p202612")).count();
        assertEquals(1, dropTrace);
    }

    @Test
    void jobHandlerSkipsWhenObsNotReady() {
        ObsMaintenanceSupport support =
                new ObsMaintenanceSupport(ObservationWriteSupport.disabled(), ensureClock);
        var handler = new ObsPartitionEnsureJobHandler(support);
        JobResult result = handler.execute(dummyCtx(JobCatalog.OBS_PARTITION_ENSURE));
        assertEquals(true, result.detail().get("skipped"));
        assertEquals(0, store.addCalls());
    }

    @Test
    void purgeHandlerThrowsOnFailureSoJobIsNotMarkedSuccess() {
        Clock purgeClock = fixed(2027, 1, 31, 0, 0);
        store.seedAllTables(YearMonth.of(2026, 12));
        store.failNextDrop();
        ObsPartitionPurgeJobHandler handler =
                new ObsPartitionPurgeJobHandler(ObsMaintenanceSupport.forTest(store, purgeClock));
        assertThrows(IllegalStateException.class, () -> handler.execute(dummyCtx(JobCatalog.OBS_PARTITION_PURGE)));
    }

    @Test
    void ensureHandlerSucceedsAndPurgeJobCodeIsIndependent() {
        store.seedAllTables(YearMonth.of(2026, 12));
        ObsPartitionEnsureJobHandler ensure =
                new ObsPartitionEnsureJobHandler(ObsMaintenanceSupport.forTest(store, ensureClock));
        JobResult result = ensure.execute(dummyCtx(JobCatalog.OBS_PARTITION_ENSURE));
        assertEquals(true, result.detail().get("ok"));
        assertFalse(JobCatalog.OBS_PARTITION_ENSURE.equals(JobCatalog.OBS_PARTITION_PURGE));
    }

    @Test
    void whitelistRejectsNonObsTables() {
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionTable.requireKnown("sys_job_def"));
        assertThrows(IllegalArgumentException.class, () -> ObsPartitionNames.requireValidPartitionName("p;drop"));
    }

    private static JobContext dummyCtx(String code) {
        return new JobContext(code, "run-1", "MANUAL", null, Clock.system(SH), Instant.now().plusSeconds(60));
    }

    private static Clock fixed(int y, int m, int d, int h, int min) {
        Instant instant = LocalDateTime.of(y, m, d, h, min).atZone(SH).toInstant();
        return Clock.fixed(instant, SH);
    }
}
