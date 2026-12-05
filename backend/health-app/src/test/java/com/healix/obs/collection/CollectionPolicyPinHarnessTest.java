package com.healix.obs.collection;

import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentModelSource;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.SettableObservationClock;
import com.healix.obs.attribution.TenantAttributionService;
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
import com.healix.obs.sidecar.ObservationRuntime;
import com.healix.obs.sidecar.ObservationSidecar;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D13 开关切换与 Trace 级 Profile 钉扎：在途 Trace 不受后续切换影响。
 */
class CollectionPolicyPinHarnessTest {

    private SettableObservationClock clock;
    private InMemoryObsCoreStore coreStore;
    private InMemoryObsDetailStore detailStore;
    private ObservationPipeline pipeline;
    private CollectionPolicy policy;
    private ObservationSidecar sidecar;
    private ObservationRuntime runtime;

    @BeforeEach
    void setUp() {
        clock = new SettableObservationClock(2_000L);
        coreStore = new InMemoryObsCoreStore();
        detailStore = new InMemoryObsDetailStore();
        ObsWriteCounters counters = new ObsWriteCounters();
        TenantAttributionService attribution = TenantAttributionService.withoutMembershipLookup();
        ObsCoreTxnWriter coreWriter =
                new ObsCoreTxnWriter(new InMemoryDataSource(coreStore), coreStore, counters, millis -> {
                });
        ObsDetailRegistry registry = new ObsDetailRegistry();
        ObsDetailBatchWriter detailWriter =
                new ObsDetailBatchWriter(new NoopDataSource(), detailStore, counters, millis -> {
                });
        BatchingDetailSink sink = new BatchingDetailSink(clock, registry, detailWriter, counters, true);
        PendingCoreTxnHandler handler = new PendingCoreTxnHandler(coreWriter, attribution);
        pipeline = new ObservationPipeline(clock, handler, registry, sink, counters);
        policy = CollectionPolicy.off();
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
    void inFlightTraceKeepsOffProfileAfterD13TurnedOn() throws Exception {
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-a")
                .sessionId("sess-pin-off"));

        CollectionProfile pinned =
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow();
        assertEquals(CollectionProfile.VERSION_V1_OFF, pinned.version());
        assertFalse(pinned.successDetailCollectionCapable());

        // 中途打开 D13：在途 Trace 仍用 OFF Profile
        policy.setD13Enabled(true);
        assertTrue(policy.isD13Enabled());
        assertEquals(
                CollectionProfile.VERSION_V1_OFF,
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow().version());

        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 5L, 1, 2, "STOP");
        ctx.closeCompleted();

        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "pin-test-writer");
        writer.start();
        writer.join(5_000L);

        assertFalse(coreStore.header(ctx.traceId()).orElseThrow().detailSampled());
        assertTrue(detailStore.allWritten().stream().noneMatch(d -> d.kind() == ObsDetailKind.MODEL));
    }

    @Test
    void newTraceAfterD13OnUsesBoundedProfileAndSamples() throws Exception {
        policy.setD13Enabled(true);

        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-b")
                .sessionId("sess-pin-on"));

        CollectionProfile pinned =
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow();
        assertEquals(CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT, pinned.version());
        assertTrue(pinned.successDetailCollectionCapable());
        assertTrue(pinned.modelSuccessDetailCapable());
        assertTrue(pinned.toolSuccessDetailCapable());

        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 5L, 3, 4, "STOP");
        ctx.closeCompleted();

        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "pin-test-writer-on");
        writer.start();
        writer.join(5_000L);

        assertTrue(coreStore.header(ctx.traceId()).orElseThrow().detailSampled());
        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.MODEL));
    }

    @Test
    void turningD13OffDoesNotChangeAlreadyPinnedOnTrace() throws Exception {
        policy.setD13Enabled(true);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-c")
                .sessionId("sess-pin-sticky-on"));

        assertEquals(
                CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT,
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow().version());

        policy.setD13Enabled(false);
        assertFalse(policy.isD13Enabled());
        assertEquals(
                CollectionProfile.VERSION_V1_BOUNDED_FULL_ATTEMPT,
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow().version());

        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "m", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "m", 1L, 1, 1, "STOP");
        ctx.closeCompleted();

        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "pin-test-writer-sticky");
        writer.start();
        writer.join(5_000L);

        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.MODEL));
    }
}
