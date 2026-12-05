package com.healix.obs.attribution;

import com.healix.obs.ObservationPipeline;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.core.ObsCorePendingRequest;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.healix.obs.detail.BatchingDetailSink;
import com.healix.obs.detail.InMemoryObsDetailStore;
import com.healix.obs.detail.NoopDataSource;
import com.healix.obs.detail.ObsDetailBatchWriter;
import com.healix.obs.detail.ObsDetailRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenantAttributionPipelineTest {

    private static final LocalDateTime START = LocalDateTime.of(2026, 12, 15, 11, 0, 0);

    private SettableObservationClock clock;
    private InMemoryObsCoreStore coreStore;
    private ObsWriteCounters counters;
    private RecordingMembershipLookup lookup;
    private TenantAttributionService attribution;
    private ObservationPipeline pipeline;
    private AtomicReference<String> tenantAtCommit;
    private List<String> eventOrder;

    @BeforeEach
    void setUp() {
        clock = new SettableObservationClock(1_000L);
        coreStore = new InMemoryObsCoreStore();
        counters = new ObsWriteCounters();
        lookup = new RecordingMembershipLookup();
        attribution = new TenantAttributionService(lookup);
        tenantAtCommit = new AtomicReference<>();
        eventOrder = new CopyOnWriteArrayList<>();

        ObsCoreTxnWriter coreWriter = new ObsCoreTxnWriter(
                new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter = new ObsDetailBatchWriter(
                new NoopDataSource(), new InMemoryObsDetailStore(), counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        PendingCoreTxnHandler handler = new PendingCoreTxnHandler(coreWriter, attribution);
        handler.setBeforeCommitHook(tenantId -> {
            eventOrder.add("COMMIT:" + tenantId);
            tenantAtCommit.set(tenantId);
        });
        pipeline = new ObservationPipeline(clock, handler, registry, sink, counters);
    }

    @Test
    void careCopilotUsesSessionTenantOnly() {
        assertTrue(pipeline.offerCore(carePending("c1", "tenant-care", "org-1")).accepted());
        assertEquals(0, lookup.calls.get());
        pipeline.tick();
        assertEquals("tenant-care", coreStore.header("c1").orElseThrow().tenantId());
        assertEquals("tenant-care", coreStore.lookup("c1").orElseThrow().tenantId());
        assertEquals(1L, coreStore.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-care", "CARE_COPILOT"));
        assertEquals("org-1", coreStore.header("c1").orElseThrow().orgId());
        assertEquals(0, attribution.membershipLookupCalls());
    }

    @Test
    void careCopilotBlankSessionIsUnaffiliatedAndIgnoresOtherHints() {
        assertTrue(pipeline.offerCore(carePending("c2", null, "org-should-remain")).accepted());
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("c2").orElseThrow().tenantId());
        assertEquals(1L, coreStore.requestCount(
                START.withMinute(0).withSecond(0).withNano(0), ObsTenantIds.UNAFFILIATED, "CARE_COPILOT"));
        assertEquals(0, lookup.calls.get());
    }

    @Test
    void patientPendingRejectsSessionTenantIdField() {
        assertThrows(IllegalArgumentException.class, () -> patientPending("p-bad", "people-1", "sneaky-tenant"));
    }

    @Test
    void patientSingleMembershipAttributed() {
        lookup.tenantIds = List.of("tenant-p");
        assertTrue(pipeline.offerCore(patientPending("p1", "people-1", null)).accepted());
        assertEquals(0, lookup.calls.get());
        pipeline.tick();
        assertEquals(1, lookup.calls.get());
        assertEquals("tenant-p", coreStore.header("p1").orElseThrow().tenantId());
        assertEquals(null, coreStore.header("p1").orElseThrow().orgId());
        assertEquals(1L, coreStore.requestCount(START.withMinute(0).withSecond(0).withNano(0), "tenant-p", "PATIENT"));
    }

    @Test
    void patientMultipleSameTenant() {
        lookup.tenantIds = List.of("tenant-p", "tenant-p");
        pipeline.offerCore(patientPending("p2", "people-2", null));
        pipeline.tick();
        assertEquals("tenant-p", coreStore.header("p2").orElseThrow().tenantId());
    }

    @Test
    void patientMultipleDifferentTenants() {
        lookup.tenantIds = List.of("t-a", "t-b");
        pipeline.offerCore(patientPending("p3", "people-3", null));
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("p3").orElseThrow().tenantId());
    }

    @Test
    void patientNullMembershipTenant() {
        lookup.tenantIds = new ArrayList<>();
        lookup.tenantIds.add(null);
        pipeline.offerCore(patientPending("p4", "people-4", null));
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("p4").orElseThrow().tenantId());
    }

    @Test
    void patientNoMembership() {
        lookup.tenantIds = List.of();
        pipeline.offerCore(patientPending("p5", "people-5", null));
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("p5").orElseThrow().tenantId());
    }

    @Test
    void patientMapperThrowsDegradesToUnaffiliated() {
        lookup.throwOnCall = true;
        pipeline.offerCore(patientPending("p6", "people-6", null));
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("p6").orElseThrow().tenantId());
        assertTrue(coreStore.header("p6").isPresent());
        assertEquals(1L, coreStore.requestCount(
                START.withMinute(0).withSecond(0).withNano(0), ObsTenantIds.UNAFFILIATED, "PATIENT"));
    }

    @Test
    void requestThreadOfferDoesNotCallMapper() {
        Thread offerThread = Thread.currentThread();
        lookup.tenantIds = List.of("tenant-p");
        pipeline.offerCore(patientPending("p7", "people-7", null));
        assertEquals(0, lookup.calls.get());
        assertTrue(lookup.callerThreads.isEmpty());
        pipeline.tick();
        assertEquals(1, lookup.calls.get());
        assertFalse(lookup.callerThreads.contains(offerThread.getName()) && lookup.calls.get() == 0);
        // offer 在当前线程；lookup 在 tick 线程（同线程单测，但调用发生在 tick 之后）
        assertEquals(1, lookup.calls.get());
    }

    @Test
    void attributionCompletesBeforeCoreCommit() {
        lookup.tenantIds = List.of("tenant-p");
        lookup.onCall = () -> eventOrder.add("LOOKUP");
        pipeline.offerCore(patientPending("p8", "people-8", null));
        pipeline.tick();
        assertEquals(List.of("LOOKUP", "COMMIT:tenant-p"), eventOrder);
        assertEquals("tenant-p", tenantAtCommit.get());
    }

    @Test
    void headerAndHourlyShareSameTenant() {
        lookup.tenantIds = List.of("tenant-same");
        pipeline.offerCore(patientPending("p9", "people-9", null));
        pipeline.tick();
        String headerTenant = coreStore.header("p9").orElseThrow().tenantId();
        String lookupTenant = coreStore.lookup("p9").orElseThrow().tenantId();
        assertEquals(headerTenant, lookupTenant);
        assertEquals(1L, coreStore.requestCount(
                START.withMinute(0).withSecond(0).withNano(0), headerTenant, "PATIENT"));
        assertEquals(0L, coreStore.requestCount(
                START.withMinute(0).withSecond(0).withNano(0), ObsTenantIds.UNAFFILIATED, "PATIENT"));
    }

    @Test
    void sameTraceAttributedOnlyOnceEvenIfResolveCalledAgain() {
        lookup.tenantIds = List.of("tenant-once");
        ObsCorePendingRequest pending = patientPending("p10", "people-10", null);
        pipeline.offerCore(pending);
        pipeline.tick();
        assertEquals(1, attribution.membershipLookupCalls());
        // 再次 resolve 走缓存，不再查库
        assertEquals("tenant-once", attribution.resolve(pending));
        assertEquals(1, attribution.membershipLookupCalls());
        assertEquals(2, attribution.resolveCalls());
    }

    @Test
    void blankPeopleIdUnaffiliatedWithoutLookup() {
        pipeline.offerCore(patientPending("p11", null, null));
        pipeline.tick();
        assertEquals(0, attribution.membershipLookupCalls());
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header("p11").orElseThrow().tenantId());
    }

    private static ObsCorePendingRequest carePending(String traceId, String sessionTenant, String orgId) {
        return new ObsCorePendingRequest(
                traceId, "exec-" + traceId, START, START.plusSeconds(1),
                TenantAttributionRules.AGENT_CARE_COPILOT, sessionTenant, orgId,
                null, null, null, "staff-1", null, 50L, "SUCCESS",
                null, null, null, false, null, null, null, true, 0, 0, null);
    }

    private static ObsCorePendingRequest patientPending(String traceId, String peopleId, String forbiddenSession) {
        return new ObsCorePendingRequest(
                traceId, "exec-" + traceId, START, START.plusSeconds(1),
                TenantAttributionRules.AGENT_PATIENT, forbiddenSession, "org-must-be-cleared",
                null, null, peopleId, null, null, 50L, "SUCCESS",
                null, null, null, false, null, null, null, true, 0, 0, null);
    }

    private static final class RecordingMembershipLookup implements MembershipTenantLookup {
        volatile List<String> tenantIds = List.of();
        volatile boolean throwOnCall;
        volatile Runnable onCall;
        final AtomicInteger calls = new AtomicInteger();
        final List<String> callerThreads = new CopyOnWriteArrayList<>();

        @Override
        public List<String> listActiveTenantIdsByPeople(String peopleId) {
            calls.incrementAndGet();
            callerThreads.add(Thread.currentThread().getName());
            if (onCall != null) {
                onCall.run();
            }
            if (throwOnCall) {
                throw new RuntimeException("mapper down");
            }
            return tenantIds;
        }
    }
}
