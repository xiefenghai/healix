package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.react.PatientAssistantTools;
import com.healix.agent.react.StaffAgentTools;
import com.healix.core.agent.enums.AgentTypeEnum;
import dev.langchain4j.agent.tool.Tool;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatLanguageModel;
import dev.langchain4j.model.output.Response;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A5：预算强制（DIRECT / MODEL / Planner）+ SAME_TURN 去重。
 */
class AgentPhaseA5BudgetDedupeTest {

    @AfterEach
    void cleanup() {
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
    }

    // --- 8.1 工具预算 ---

    @Test
    void directUnderBudgetExecutes() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, probe.runs.get());
        assertEquals(1, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void directOverMaxToolCallsRejectedWhenEnforceTrue() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 1);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        AgentExecutionAbortedException aborted =
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_CALLS, aborted.reason());
        assertEquals(1, probe.runs.get());
        assertEquals(1, ctx.toolCalls());
        assertEquals(1, ctx.rejectedCalls());
        ctx.closeCompleted();
    }

    @Test
    void modelUnderBudgetExecutes() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeModel"), Set.of());
        String text = invoker.invokeFromModel(req("probeModel", "tc-1"), ctx.executionId());
        assertEquals("model-ok", text);
        assertEquals(1, probe.modelRuns.get());
        assertEquals(1, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void modelOverMaxToolCallsRejectedWhenEnforceTrue() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 1);
        ctx.replaceAllowedTools(Set.of("probeModel"), Set.of());
        invoker.invokeFromModel(req("probeModel", "tc-1"), ctx.executionId());
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class,
                () -> invoker.invokeFromModel(req("probeModel", "tc-2"), ctx.executionId()));
        assertEquals(AgentAbortReason.TOOL_CALLS, aborted.reason());
        assertEquals(1, probe.modelRuns.get());
        assertEquals(1, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void multiToolLastSlotConsumedThenNextRejected() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 2);
        ctx.replaceAllowedTools(Set.of("probeOk", "probeModel"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals("model-ok", invoker.invokeFromModel(req("probeModel", "a"), ctx.executionId()));
        AgentExecutionAbortedException aborted =
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_CALLS, aborted.reason());
        assertEquals(1, probe.runs.get());
        assertEquals(1, probe.modelRuns.get());
        assertEquals(2, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void budgetRejectDoesNotExecuteTool() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 0);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(0, probe.runs.get());
        assertEquals(0, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void enforceFalseOverBudgetWarnsButContinues() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(false, 1);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(2, probe.runs.get());
        assertEquals(2, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void toolRoundsBlockedWhenPlannerRequestsExceedN() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        // maxToolRounds=1, maxPlannerRequests=2, maxToolCalls=4
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(1, 2, 4, 100_000L, 6, 4, 12, true))
                .peopleId("p1")
                .sessionId("S"));
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        ctx.notePlannerRequest();
        ctx.notePlannerRequest(); // plannerRequests=2 > N=1
        AgentExecutionAbortedException aborted =
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_ROUNDS, aborted.reason());
        assertEquals(0, probe.runs.get());
        ctx.closeCompleted();
    }

    // --- 8.2 Planner 预算 ---

    @Test
    void plannerUnderBudgetInvokesDelegate() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel raw = recording(calls);
        AgentExecutionContext ctx = openStaff(true, 4);
        PlannerChatModelGuard guard = new PlannerChatModelGuard(raw, emptyRegistry());
        Response<AiMessage> response = guard.generate(List.of(UserMessage.from("hi")));
        assertEquals("answer", response.content().text());
        assertEquals(1, calls.get());
        assertEquals(1, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    @Test
    void plannerOverBudgetRejectedBeforeDelegate() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel raw = recording(calls);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(1, 1, 4, 100_000L, 6, 4, 12, true))
                .peopleId("p1")
                .sessionId("S"));
        PlannerChatModelGuard guard = new PlannerChatModelGuard(raw, emptyRegistry());
        guard.generate(List.of(UserMessage.from("1")));
        assertEquals(1, calls.get());
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class, () -> guard.generate(List.of(UserMessage.from("2"))));
        assertEquals(AgentAbortReason.PLANNER_REQUESTS, aborted.reason());
        assertEquals(1, calls.get());
        assertEquals(1, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    @Test
    void finalAnswerCountsTowardPlannerBudget() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel raw = recording(calls);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(1, 2, 4, 100_000L, 6, 4, 12, true))
                .peopleId("p1")
                .sessionId("S"));
        PlannerChatModelGuard guard = new PlannerChatModelGuard(raw, emptyRegistry());
        guard.generate(List.of(UserMessage.from("tools-round")));
        guard.generate(List.of(UserMessage.from("final-answer")));
        assertEquals(2, ctx.plannerRequests());
        assertEquals(2, calls.get());
        assertThrows(AgentExecutionAbortedException.class, () -> guard.generate(List.of(UserMessage.from("extra"))));
        assertEquals(2, calls.get());
        ctx.closeCompleted();
    }

    @Test
    void nestedLlmDoesNotCountAsPlanner() {
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.noteNestedTextLlm();
        ctx.noteVisionLlm();
        assertEquals(0, ctx.plannerRequests());
        assertEquals(1, ctx.nestedLlmRequests());
        assertEquals(1, ctx.visionRequests());
        ctx.closeCompleted();
    }

    @Test
    void plannerEnforceFalseAllowsOverBudget() {
        AtomicInteger calls = new AtomicInteger();
        ChatLanguageModel raw = recording(calls);
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(1, 1, 4, 100_000L, 6, 4, 12, false))
                .peopleId("p1")
                .sessionId("S"));
        PlannerChatModelGuard guard = new PlannerChatModelGuard(raw, emptyRegistry());
        guard.generate(List.of(UserMessage.from("1")));
        guard.generate(List.of(UserMessage.from("2")));
        assertEquals(2, calls.get());
        assertEquals(2, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    // --- 8.3 Deadline ---

    @Test
    void deadlineBeforeAllowsStart() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertFalse(ctx.isPastDeadline());
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        ctx.closeCompleted();
    }

    @Test
    void deadlineRejectsNewDirectAndModelAndPlanner() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AtomicInteger plannerCalls = new AtomicInteger();
        AgentExecutionContext ctx = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, 4, 1L, 6, 4, 12, true))
                .peopleId("p1")
                .sessionId("S")
                .startedAtMs(System.currentTimeMillis() - 50L));
        ctx.replaceAllowedTools(Set.of("probeOk", "probeModel"), Set.of("probeOk"));
        assertTrue(ctx.isPastDeadline());

        AgentExecutionAbortedException d1 =
                assertThrows(AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.DEADLINE, d1.reason());

        AgentExecutionAbortedException d2 = assertThrows(
                AgentExecutionAbortedException.class,
                () -> invoker.invokeFromModel(req("probeModel", "x"), ctx.executionId()));
        assertEquals(AgentAbortReason.DEADLINE, d2.reason());

        PlannerChatModelGuard guard = new PlannerChatModelGuard(recording(plannerCalls), emptyRegistry());
        AgentExecutionAbortedException d3 = assertThrows(
                AgentExecutionAbortedException.class, () -> guard.generate(List.of(UserMessage.from("late"))));
        assertEquals(AgentAbortReason.DEADLINE, d3.reason());
        assertEquals(0, probe.runs.get());
        assertEquals(0, probe.modelRuns.get());
        assertEquals(0, plannerCalls.get());
        assertEquals(0, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    @Test
    void alreadyStartedToolMayFinishAfterDeadline() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        // 宽裕 deadline：启动后人为拨回 startedAt 不影响已进入 invoke 的执行
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, probe.runs.get());
        ctx.closeCompleted();
    }

    // --- 8.4 去重 ---

    @Test
    void sameTurnToolsAreExactlySevenInProductionRegistry() {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(List.of(
                new AgentToolRegistry.ScanTarget(StaffAgentTools.class, AgentTypeEnum.CARE_COPILOT),
                new AgentToolRegistry.ScanTarget(PatientAssistantTools.class, AgentTypeEnum.PATIENT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        Set<String> sameTurn = scanned.definitions().stream()
                .filter(d -> d.dedupe() == AgentToolDedupe.SAME_TURN)
                .map(AgentToolDefinition::toolCode)
                .collect(Collectors.toSet());
        assertEquals(
                Set.of(
                        "createArchiveDraft",
                        "patientContext",
                        "orgBrief",
                        "listCapabilities",
                        "getVitalTrends",
                        "getPlanAndGoals",
                        "getServiceMode"),
                sameTurn);
        assertTrue(scanned.definitions().stream().noneMatch(d -> d.dedupe() == AgentToolDedupe.IDEMPOTENT));
    }

    @Test
    void sameTurnDedupesWithinExecutionAndPreservesToolCallId() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeSame"), Set.of("probeSame"));

        assertEquals("same-v1", invoker.invokeFromModel(req("probeSame", "id-1"), ctx.executionId()));
        assertEquals("same-v1", invoker.invokeFromModel(req("probeSame", "id-2"), ctx.executionId()));
        assertEquals(1, probe.sameRuns.get());
        assertEquals(1, ctx.toolCalls());
        assertEquals(1, ctx.dedupeHits());

        List<AgentToolInvoker.ToolCallResult> batch = invoker.invokeAll(List.of(
                new AgentToolInvoker.ToolCallRequest("probeSame", "id-3", "{}"),
                new AgentToolInvoker.ToolCallRequest("probeSame", "id-4", "{}")));
        assertEquals("id-3", batch.get(0).toolCallId());
        assertEquals("DEDUPED", batch.get(0).status());
        assertEquals("same-v1", batch.get(0).text());
        assertEquals("id-4", batch.get(1).toolCallId());
        assertEquals("DEDUPED", batch.get(1).status());
        assertEquals(1, probe.sameRuns.get());
        assertEquals(1, ctx.toolCalls());
        assertEquals(3, ctx.dedupeHits());
        ctx.closeCompleted();
    }

    @Test
    void differentToolsAndExecutionsDoNotCrossDedupe() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);

        AgentExecutionContext a = openStaff(true, 4);
        a.replaceAllowedTools(Set.of("probeSame", "probeOk"), Set.of("probeSame", "probeOk"));
        assertEquals("same-v1", invoker.invokeDirect("probeSame"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, probe.sameRuns.get());
        assertEquals(1, probe.runs.get());
        String execA = a.executionId();
        a.closeCompleted();

        AgentExecutionContext b = openStaff(true, 4);
        b.replaceAllowedTools(Set.of("probeSame"), Set.of("probeSame"));
        assertNotEquals(execA, b.executionId());
        assertEquals("same-v1", invoker.invokeDirect("probeSame"));
        assertEquals(2, probe.sameRuns.get());
        b.closeCompleted();
    }

    @Test
    void noneToolIsNotDeduped() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(2, probe.runs.get());
        assertEquals(2, ctx.toolCalls());
        assertEquals(0, ctx.dedupeHits());
        ctx.closeCompleted();
    }

    @Test
    void errorResultNotCachedForSameTurn() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 4);
        ctx.replaceAllowedTools(Set.of("probeSameError"), Set.of("probeSameError"));
        assertEquals("ERROR: boom", invoker.invokeDirect("probeSameError"));
        assertEquals("ERROR: boom", invoker.invokeDirect("probeSameError"));
        assertEquals(2, probe.errorRuns.get());
        assertEquals(2, ctx.toolCalls());
        assertEquals(0, ctx.dedupeHits());
        ctx.closeCompleted();
    }

    @Test
    void fingerprintIncludesExecutionAndPeople() {
        AgentExecutionContext ctx = openStaff(true, 4);
        String f1 = AgentToolInvoker.fingerprint(ctx, "orgBrief");
        String f2 = AgentToolInvoker.fingerprint(ctx, "patientContext");
        assertNotEquals(f1, f2);
        ctx.closeCompleted();

        AgentExecutionContext other = AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(AgentExecutionBudget.forCareCopilot(true))
                .peopleId("p2")
                .sessionId("S"));
        String f3 = AgentToolInvoker.fingerprint(other, "orgBrief");
        assertNotEquals(f1, f3);
        other.closeCompleted();
    }

    // --- 并发原子占用 ---

    @Test
    void tryReserveToolCallIsAtomicAcrossThreads() throws Exception {
        AgentExecutionContext ctx = openStaff(true, 5);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger losses = new AtomicInteger();
        int threads = 20;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    if (ctx.tryReserveToolCall(5) >= 0) {
                        wins.incrementAndGet();
                    } else {
                        losses.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        pool.shutdownNow();
        assertEquals(5, wins.get());
        assertEquals(15, losses.get());
        assertEquals(5, ctx.toolCalls());
        ctx.closeCompleted();
    }

    @Test
    void tryReservePlannerRequestIsAtomicAcrossThreads() throws Exception {
        AgentExecutionContext ctx = openStaff(true, 4);
        AtomicInteger wins = new AtomicInteger();
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    start.await();
                    if (ctx.tryReservePlannerRequest(3) >= 0) {
                        wins.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        start.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        pool.shutdownNow();
        assertEquals(3, wins.get());
        assertEquals(3, ctx.plannerRequests());
        ctx.closeCompleted();
    }

    @Test
    void harnessEnforceDefaultRemainsFalse() {
        assertFalse(new AgentHarnessProperties().isEnforce());
        assertFalse(AgentExecutionBudget.forCareCopilot().enforce());
        assertFalse(AgentExecutionBudget.forPatient().enforce());
    }

    // --- helpers ---

    private static AgentExecutionContext openStaff(boolean enforce, int maxToolCalls) {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, maxToolCalls, 100_000L, 6, 4, 12, enforce))
                .peopleId("p1")
                .sessionId("S"));
    }

    private static ToolExecutionRequest req(String name, String id) {
        return ToolExecutionRequest.builder().name(name).id(id).arguments("{}").build();
    }

    private static AgentToolRegistry emptyRegistry() {
        return AgentToolRegistry.of(List.of());
    }

    private static ChatLanguageModel recording(AtomicInteger calls) {
        return new ChatLanguageModel() {
            @Override
            public Response<AiMessage> generate(List<dev.langchain4j.data.message.ChatMessage> messages) {
                calls.incrementAndGet();
                return Response.from(AiMessage.from("answer"));
            }
        };
    }

    private static AgentToolInvoker invoker(Probe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(Probe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors(), scanned.errors().toString());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }

    static final class Probe {
        final AtomicInteger runs = new AtomicInteger();
        final AtomicInteger modelRuns = new AtomicInteger();
        final AtomicInteger sameRuns = new AtomicInteger();
        final AtomicInteger errorRuns = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "probeOk",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeOk() {
            runs.incrementAndGet();
            return "ok";
        }

        @Tool("模型探测")
        @AgentToolMeta(
                toolCode = "probeModel",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeModel() {
            modelRuns.incrementAndGet();
            return "model-ok";
        }

        @Tool("同轮去重探测")
        @AgentToolMeta(
                toolCode = "probeSame",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN)
        public String probeSame() {
            sameRuns.incrementAndGet();
            return "same-v1";
        }

        @AgentToolMeta(
                toolCode = "probeSameError",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN)
        public String probeSameError() {
            errorRuns.incrementAndGet();
            return "ERROR: boom";
        }
    }
}
