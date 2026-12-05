package com.healix.obs.sidecar;

import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentModelSource;
import com.healix.agent.observation.QueueOfferStatus;
import com.healix.agent.observation.TerminalStatus;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.attribution.ObsTenantIds;
import com.healix.obs.attribution.TenantAttributionService;
import com.healix.obs.collection.CollectionPolicy;
import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.healix.obs.detail.BatchingDetailSink;
import com.healix.obs.detail.InMemoryObsDetailStore;
import com.healix.obs.detail.NoopDataSource;
import com.healix.obs.detail.ObsDetailBatchWriter;
import com.healix.obs.detail.ObsDetailKind;
import com.healix.obs.detail.ObsDetailRegistry;
import com.healix.obs.detail.ObsModelDetail;
import com.healix.obs.detail.ObsToolDetail;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Harness 旁路接入：真实 AgentExecutionContext 生命周期 + 内存 Pipeline。
 * 类别：Mock/Stub（内存库）+ Harness 单元路径；非真实 MySQL / 非真实模型。
 */
class ObservationSidecarHarnessTest {

    private SettableObservationClock clock;
    private InMemoryObsCoreStore coreStore;
    private InMemoryObsDetailStore detailStore;
    private ObsWriteCounters counters;
    private RecordingMembershipLookup lookup;
    private TenantAttributionService attribution;
    private ObservationPipeline pipeline;
    private ObservationSidecar sidecar;
    private ObservationRuntime runtime;
    private AtomicReference<Thread> membershipThread;
    private List<String> eventOrder;

    @BeforeEach
    void setUp() {
        setUpWithPolicy(CollectionPolicy.off());
    }

    private void setUpWithPolicy(CollectionPolicy policy) {
        if (runtime != null) {
            runtime.close();
        }
        clock = new SettableObservationClock(1_000L);
        coreStore = new InMemoryObsCoreStore();
        detailStore = new InMemoryObsDetailStore();
        counters = new ObsWriteCounters();
        membershipThread = new AtomicReference<>();
        eventOrder = new CopyOnWriteArrayList<>();
        lookup = new RecordingMembershipLookup(membershipThread, eventOrder);
        attribution = new TenantAttributionService(lookup);

        ObsCoreTxnWriter coreWriter = new ObsCoreTxnWriter(
                new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter = new ObsDetailBatchWriter(
                new NoopDataSource(), detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        PendingCoreTxnHandler handler = new PendingCoreTxnHandler(coreWriter, attribution);
        handler.setBeforeCommitHook(tenantId -> eventOrder.add("COMMIT:" + tenantId));
        pipeline = new ObservationPipeline(clock, handler, registry, sink, counters);
        runtime = ObservationRuntime.forTest(pipeline, policy, clock, attribution);
        sidecar = runtime.sidecar().orElseThrow();
    }

    @AfterEach
    void tearDown() {
        AgentExecutionContext cur = AgentExecutionContext.current();
        if (cur != null && !cur.isClosed()) {
            cur.closeCompleted();
        }
        if (runtime != null) {
            runtime.close();
        }
        AgentExecutionLog.setObserver(null);
    }

    @Test
    void patientHappyPathProducesTraceAndDetails() throws Exception {
        lookup.tenantIds = List.of("tenant-p");
        Thread requestThread = Thread.currentThread();
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("people-1")
                .accountId("acc-1")
                .sessionId("sess-p"));
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 12L, 10, 20, "STOP");
        var span = ctx.beginToolCall("patientContext", "MODEL", "READ", 1, "tc-1");
        ctx.completeToolCall(span, "OK", 32, null, null, null, false);
        ctx.closeCompleted();

        assertEquals(0, lookup.calls.get(), "请求线程不得触发 Membership");
        assertNull(membershipThread.get());

        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "test-obs-writer");
        writer.start();
        writer.join(5_000L);
        assertFalse(writer.isAlive());

        assertNotNull(membershipThread.get());
        assertEquals("test-obs-writer", membershipThread.get().getName());
        assertTrue(membershipThread.get() != requestThread);
        assertTrue(eventOrder.indexOf("LOOKUP") < eventOrder.indexOf("COMMIT:tenant-p"));

        var header = coreStore.header(ctx.traceId()).orElseThrow();
        assertEquals("tenant-p", header.tenantId());
        assertEquals(TerminalStatus.SUCCESS.name(), header.status());
        assertEquals("tenant-p", coreStore.lookup(ctx.traceId()).orElseThrow().tenantId());
        assertTrue(header.modelCallCount() >= 1);
        assertTrue(header.toolCallCount() >= 1);
        assertNull(header.tokenTotal());
        assertFalse(header.tokenComplete());
        // 生产默认 NeverSample：成功明细不落库，头仍提交
        assertTrue(detailStore.allWritten().stream().noneMatch(d -> d.kind() == ObsDetailKind.MODEL));
        assertTrue(detailStore.allWritten().stream().noneMatch(d -> d.kind() == ObsDetailKind.TOOL));
        assertFalse(header.detailSampled());
    }

    @Test
    void sampledSuccessDetailsWriteModelAndTool() throws Exception {
        setUpWithPolicy(CollectionPolicy.boundedFullAttemptOn());
        lookup.tenantIds = List.of("tenant-p");
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("people-1")
                .sessionId("sess-sample"));
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 12L, 10, 20, "STOP");
        var span = ctx.beginToolCall("patientContext", "MODEL", "READ", 1, "tc-1");
        ctx.completeToolCall(span, "OK", 32, null, null, null, false);
        ctx.closeCompleted();

        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "test-obs-writer");
        writer.start();
        writer.join(5_000L);

        assertTrue(coreStore.header(ctx.traceId()).orElseThrow().detailSampled());
        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.MODEL));
        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.TOOL));
        ObsModelDetail model = detailStore.allWritten().stream()
                .filter(d -> d instanceof ObsModelDetail)
                .map(d -> (ObsModelDetail) d)
                .findFirst()
                .orElseThrow();
        assertEquals(10, model.promptTokens());
        assertEquals(20, model.completionTokens());
        assertNull(model.totalTokens());
    }

    @Test
    void careCopilotUsesSessionTenantOnly() {
        lookup.tenantIds = List.of("should-not-use");
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .orgId("org-1")
                .staffId("staff-1")
                .sessionId("sess-c"));
        ctx.closeCompleted();
        pipeline.tick();

        assertEquals(0, lookup.calls.get());
        assertEquals("tenant-care", coreStore.header(ctx.traceId()).orElseThrow().tenantId());
        assertEquals("org-1", coreStore.header(ctx.traceId()).orElseThrow().orgId());
        assertEquals("tenant-care", coreStore.lookup(ctx.traceId()).orElseThrow().tenantId());
    }

    @Test
    void failedExecutionOffersTerminalFailedAndErrorDetail() {
        lookup.tenantIds = List.of("tenant-p");
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("people-1")
                .sessionId("sess-f"));
        ctx.close(AgentAbortReason.FAILED, "boom");
        pipeline.tick();
        pipeline.flushDetailsNow();

        assertEquals(TerminalStatus.FAILED.name(), coreStore.header(ctx.traceId()).orElseThrow().status());
        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.ERROR));
    }

    @Test
    void clientGoneMapsToAborted() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .sessionId("sess-ab"));
        ctx.close(AgentAbortReason.CLIENT_GONE, "sse");
        pipeline.tick();
        assertEquals(TerminalStatus.ABORTED.name(), coreStore.header(ctx.traceId()).orElseThrow().status());
    }

    @Test
    void duplicateCloseDoesNotDoubleOfferCore() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .sessionId("sess-dup"));
        ctx.closeCompleted();
        ctx.closeCompleted();
        pipeline.tick();
        assertEquals(1, coreStore.headerInserts());
        assertEquals(1L, coreStore.requestCount(
                coreStore.header(ctx.traceId()).orElseThrow().startTime()
                        .withMinute(0).withSecond(0).withNano(0),
                "tenant-care",
                "CARE_COPILOT"));
    }

    @Test
    void toolRejectedProducesKeepDetail() {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .sessionId("sess-rej"));
        ctx.recordToolRejected("generateCarePlan", "MODEL", "NOT_ALLOWED", "tc-r");
        ctx.closeCompleted();
        pipeline.tick();
        pipeline.flushDetailsNow();
        ObsToolDetail tool = detailStore.allWritten().stream()
                .filter(d -> d instanceof ObsToolDetail)
                .map(d -> (ObsToolDetail) d)
                .findFirst()
                .orElseThrow();
        assertEquals("REJECTED", tool.status());
    }

    @Test
    void membershipLookupExceptionDegradesToUnaffiliated() {
        lookup.fail = true;
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("people-x")
                .sessionId("sess-x"));
        ctx.closeCompleted();
        pipeline.tick();
        assertEquals(ObsTenantIds.UNAFFILIATED, coreStore.header(ctx.traceId()).orElseThrow().tenantId());
    }

    @Test
    void observerThrowDoesNotBreakClose() {
        AgentExecutionLog.setObserver((level, event, fields) -> {
            throw new RuntimeException("sidecar boom");
        });
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("t")
                .sessionId("s"));
        ctx.closeCompleted();
        assertTrue(ctx.isClosed());
        assertNull(AgentExecutionContext.current());
    }

    @Test
    void queueFullDoesNotChangeBusinessClose() {
        for (int i = 0; i < com.healix.agent.observation.ObservationLimits.CORE_QUEUE_CAPACITY; i++) {
            pipeline.offerCore(carePending("fill-" + i));
        }
        var rejected = pipeline.offerCore(carePending("overflow"));
        assertEquals(QueueOfferStatus.REJECTED_FULL, rejected.status());

        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .sessionId("sess-full"));
        ctx.closeCompleted();
        assertTrue(ctx.isClosed());
        assertNull(AgentExecutionContext.current());
    }

    private com.healix.obs.core.ObsCorePendingRequest carePending(String traceId) {
        return new com.healix.obs.core.ObsCorePendingRequest(
                traceId,
                "exec-" + traceId,
                java.time.LocalDateTime.of(2026, 12, 15, 11, 0, 0),
                java.time.LocalDateTime.of(2026, 12, 15, 11, 0, 1),
                "CARE_COPILOT",
                "tenant-care",
                "org-1",
                "sess",
                null,
                null,
                "staff",
                null,
                1L,
                "SUCCESS",
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                false,
                0,
                0,
                null);
    }

    private static final class RecordingMembershipLookup
            implements com.healix.obs.attribution.MembershipTenantLookup {
        final AtomicInteger calls = new AtomicInteger();
        List<String> tenantIds = new ArrayList<>();
        boolean fail;
        private final AtomicReference<Thread> membershipThread;
        private final List<String> eventOrder;

        RecordingMembershipLookup(AtomicReference<Thread> membershipThread, List<String> eventOrder) {
            this.membershipThread = membershipThread;
            this.eventOrder = eventOrder;
        }

        @Override
        public List<String> listActiveTenantIdsByPeople(String peopleId) {
            calls.incrementAndGet();
            membershipThread.set(Thread.currentThread());
            eventOrder.add("LOOKUP");
            if (fail) {
                throw new RuntimeException("membership down");
            }
            return tenantIds;
        }
    }
}
