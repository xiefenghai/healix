package com.healix.obs.fulltrace;

import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentExecutionBudget;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentModelSource;
import com.healix.agent.observation.fulltrace.CompletenessStatus;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.ObservationPipeline;
import com.healix.obs.SettableObservationClock;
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
import com.healix.obs.sidecar.ObservationRuntime;
import com.healix.obs.sidecar.ObservationSidecar;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Patient / Staff 经统一 Sidecar → Pipeline → Bridge 的真实 Harness 路径（内存库）。
 */
class FullTraceEndToEndHarnessTest {

    private ObservationRuntime runtime;
    private ObservationPipeline pipeline;
    private FullTraceBridge bridge;
    private InMemoryObsDetailStore detailStore;
    private InMemoryObsCoreStore coreStore;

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

    private void boot(CollectionPolicy policy) {
        SettableObservationClock clock = new SettableObservationClock(5_000L);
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
        bridge = new FullTraceBridge();
        runtime = ObservationRuntime.forTest(pipeline, policy, clock, attribution, bridge);
    }

    private void flush() throws Exception {
        Thread writer = new Thread(() -> {
            pipeline.tick();
            pipeline.flushDetailsNow();
        }, "ft-e2e-writer");
        writer.start();
        writer.join(5_000L);
    }

    @Test
    void patientOffProfileNeverCompleteEvenIfHeaderCommitted() throws Exception {
        boot(CollectionPolicy.off());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("people-1")
                .sessionId("sess-p-off"));
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "m", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "m", 3L, 1, 1, "STOP");
        ctx.closeCompleted();
        flush();

        assertTrue(coreStore.header(ctx.traceId()).isPresent());
        assertTrue(detailStore.allWritten().stream().noneMatch(d -> d.kind() == ObsDetailKind.MODEL));
        PublishedCompleteness pub = bridge.publish(ctx.traceId());
        assertFalse(pub.isComplete());
        assertEquals(CompletenessStatus.PARTIAL, pub.publishedStatus());
    }

    @Test
    void staffOnPathWritesEvidenceAndCanComplete() throws Exception {
        boot(CollectionPolicy.boundedFullAttemptOn());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .orgId("org-1")
                .staffId("staff-1")
                .sessionId("sess-s-on"));
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "deepseek-chat", 8L, 2, 3, "STOP");
        ctx.closeCompleted();
        flush();

        assertTrue(coreStore.header(ctx.traceId()).orElseThrow().detailSampled());
        assertTrue(detailStore.allWritten().stream().anyMatch(d -> d.kind() == ObsDetailKind.MODEL));
        PublishedCompleteness pub = bridge.publish(ctx.traceId());
        assertTrue(pub.isComplete());
        assertEquals("GATE_PASS", pub.bridgeGateReason());
    }

    @Test
    void clientGoneStillPublishesNonCompleteWhenOnWithoutEvidenceFlushTiming() throws Exception {
        boot(CollectionPolicy.boundedFullAttemptOn());
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot())
                .tenantId("tenant-care")
                .sessionId("sess-gone"));
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "m", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "m", 1L, 1, 1, "STOP");
        ctx.close(AgentAbortReason.CLIENT_GONE, "client_gone");
        // 故意不 flush：ACCEPTED ≠ WRITTEN
        PublishedCompleteness pub = bridge.publish(ctx.traceId());
        assertFalse(pub.isComplete());
    }

    @Test
    void profilePinnedAgainstMidFlightSwitch() throws Exception {
        boot(CollectionPolicy.off());
        ObservationSidecar sidecar = runtime.sidecar().orElseThrow();
        CollectionPolicy policy = runtime.collectionPolicy().orElseThrow();

        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.PATIENT.name())
                .budget(AgentExecutionBudget.forPatient())
                .peopleId("p")
                .sessionId("sess-pin"));
        assertEquals(
                "ft-collection/v1/off",
                sidecar.pinnedCollectionProfile(ctx.traceId()).orElseThrow().version());
        policy.setD13Enabled(true);
        ctx.recordModelRequest(AgentModelSource.AGENT_PLANNER, "m", 0);
        ctx.recordModelResponse(AgentModelSource.AGENT_PLANNER, "m", 1L, 1, 1, "STOP");
        ctx.closeCompleted();
        flush();
        assertFalse(bridge.publish(ctx.traceId()).isComplete());
        assertTrue(detailStore.allWritten().stream().noneMatch(d -> d.kind() == ObsDetailKind.MODEL));
    }
}
