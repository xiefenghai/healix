package com.healix.agent.harness;

import com.healix.agent.assistant.planning.HealthUnderstandingService;
import com.healix.agent.assistant.planning.HealthUnderstandingFixtures;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.healix.agent.assistant.react.PatientReActRunner;
import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.react.StaffReActRunner;
import com.healix.common.exception.BusinessException;
import com.healix.core.agent.enums.AgentTypeEnum;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;




@ExtendWith(MockitoExtension.class)
class AgentToolInvokerTest {

    @Mock
    private AgentToolInvoker runnerInvoker;
    @Mock
    private ObjectProvider<com.healix.agent.assistant.react.PatientAssistantAgent> patientAgent;

    @AfterEach
    void cleanup() {
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
    }

    @Test
    void staffAndPatientToolsRunWhenSnapshotAllowsThem() {
        StaffProbe staff = new StaffProbe();
        PatientProbe patient = new PatientProbe();
        AgentToolInvoker invoker = invokerOf(staff, patient, StaffProbe.class, PatientProbe.class);
        AgentExecutionContext staffCtx = open(AgentTypeEnum.CARE_COPILOT, "p1", true, AgentExecutionBudget.forCareCopilot());
        staffCtx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        assertEquals("ok", invoker.invokeDirect("probeOk"));
        assertEquals(1, staff.runs.get());
        assertEquals(1, staffCtx.toolCalls());
        staffCtx.closeCompleted();

        AgentExecutionContext patientCtx = open(AgentTypeEnum.PATIENT, "p1", false, AgentExecutionBudget.forPatient());
        patientCtx.replaceAllowedTools(Set.of("probePatient"), Set.of("probePatient"));
        assertEquals("c-ok", invoker.invokeDirect("probePatient"));
        assertEquals(1, patient.runs.get());
        assertEquals(patientCtx.traceId(), AgentExecutionContext.current().traceId());
        assertEquals(patientCtx.executionId(), AgentExecutionContext.current().executionId());
    }

    @Test
    void missingAndUnauthorizedToolsDoNotRun() {
        StaffProbe staff = new StaffProbe();
        PatientProbe patient = new PatientProbe();
        AgentToolInvoker invoker = invokerOf(staff, patient, StaffProbe.class, PatientProbe.class);
        AgentExecutionContext ctx = open(AgentTypeEnum.CARE_COPILOT, "p1", false, AgentExecutionBudget.forCareCopilot());
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));

        AgentExecutionAbortedException missing = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("noSuchTool"));
        assertEquals(AgentAbortReason.TOOL_NOT_FOUND, missing.reason());

        AgentExecutionAbortedException otherAgent = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probePatient"));
        assertEquals(AgentAbortReason.TOOL_NOT_ALLOWED, otherAgent.reason());

        AgentExecutionAbortedException notInSnapshot = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeNeedPatient"));
        assertEquals(AgentAbortReason.TOOL_NOT_ALLOWED, notInSnapshot.reason());

        assertEquals(0, staff.runs.get());
        assertEquals(0, patient.runs.get());
        assertEquals(0, ctx.toolCalls());
        assertTrue(ctx.rejectedCalls() >= 3);
    }

    @Test
    void budgetAndPreconditionsSkipTheMethod() {
        StaffProbe staff = new StaffProbe();
        AgentToolInvoker invoker = invokerOf(staff, null, StaffProbe.class);
        AgentExecutionContext blocked = open(
                AgentTypeEnum.CARE_COPILOT,
                "p1",
                false,
                new AgentExecutionBudget(4, 5, 0, 100_000L, 6, 4, 12, true));
        blocked.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        AgentExecutionAbortedException budget = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeOk"));
        assertEquals(AgentAbortReason.TOOL_CALLS, budget.reason());
        assertEquals(0, staff.runs.get());
        blocked.closeCompleted();

        AgentExecutionContext ctx = open(AgentTypeEnum.CARE_COPILOT, null, false, AgentExecutionBudget.forCareCopilot());
        ctx.replaceAllowedTools(Set.of(), Set.of("probeNeedPatient"));
        assertEquals("ERROR: 未选患者", invoker.invokeDirect("probeNeedPatient"));
        assertEquals(0, staff.runs.get());
        assertEquals(0, ctx.toolCalls());
        assertTrue(ctx.rejectedCalls() >= 1);
    }

    @Test
    void emptyArgumentsRunAndFieldsAreRejected() {
        StaffProbe staff = new StaffProbe();
        AgentToolInvoker invoker = invokerOf(staff, null, StaffProbe.class);
        AgentExecutionContext ctx = open(AgentTypeEnum.CARE_COPILOT, "p1", false, AgentExecutionBudget.forCareCopilot());
        ctx.replaceAllowedTools(Set.of("probeOk"), Set.of("probeOk"));
        List<AgentToolInvoker.ToolCallResult> results = invoker.invokeAll(List.of(
                new AgentToolInvoker.ToolCallRequest("probeOk", "call-empty", "{}"),
                new AgentToolInvoker.ToolCallRequest("probeOk", "call-blank", "   "),
                new AgentToolInvoker.ToolCallRequest("probeOk", "call-fields", "{\"peopleId\":\"p1\"}")));
        assertEquals("OK", results.get(0).status());
        assertEquals("call-empty", results.get(0).toolCallId());
        assertEquals("OK", results.get(1).status());
        assertEquals("REJECTED", results.get(2).status());
        assertEquals("ARGUMENTS", results.get(2).rejectionReason());
        assertEquals("call-fields", results.get(2).toolCallId());
        assertEquals(2, staff.runs.get());
    }

    @Test
    void partialFailureKeepsEachToolCallId() {
        StaffProbe staff = new StaffProbe();
        AgentToolInvoker invoker = invokerOf(staff, null, StaffProbe.class);
        AgentExecutionContext ctx = open(AgentTypeEnum.CARE_COPILOT, "p1", false, AgentExecutionBudget.forCareCopilot());
        ctx.replaceAllowedTools(Set.of("probeOk", "probeBoom"), Set.of("probeOk", "probeBoom"));
        List<AgentToolInvoker.ToolCallResult> results = invoker.invokeAll(List.of(
                new AgentToolInvoker.ToolCallRequest("probeOk", "ok-1", null),
                new AgentToolInvoker.ToolCallRequest("probeBoom", "boom-1", null)));
        assertEquals("OK", results.get(0).status());
        assertEquals("ok-1", results.get(0).toolCallId());
        assertEquals("ok", results.get(0).text());
        assertEquals("FAILED", results.get(1).status());
        assertEquals("boom-1", results.get(1).toolCallId());
        assertEquals("422", results.get(1).errorCode());
        assertNull(results.get(1).text());
        assertEquals(2, staff.runs.get());
        assertEquals(2, ctx.toolCalls());
        assertEquals(ctx.traceId(), AgentExecutionContext.current().traceId());
    }

    @Test
    void invalidRegistryDefinitionCannotBeInvokedWhenStartupValidationIsOff() {
        InvalidProbe probe = new InvalidProbe();
        AgentHarnessProperties properties = new AgentHarnessProperties();
        properties.setRegistryValidate(false);
        List<AgentToolDefinition> loaded = AgentToolRegistry.load(
                properties,
                List.of(new AgentToolRegistry.ScanTarget(InvalidProbe.class, AgentTypeEnum.CARE_COPILOT)));
        assertTrue(loaded.stream().noneMatch(definition -> "probeBad".equals(definition.toolCode())));
        assertTrue(loaded.stream().anyMatch(definition -> "probeStillGood".equals(definition.toolCode())));
        AgentToolInvoker invoker = AgentToolInvoker.forTests(AgentToolRegistry.of(loaded), probe);
        AgentExecutionContext ctx = open(AgentTypeEnum.CARE_COPILOT, "p1", false, AgentExecutionBudget.forCareCopilot());
        ctx.replaceAllowedTools(Set.of("probeBad", "probeStillGood"), Set.of("probeBad", "probeStillGood"));
        AgentExecutionAbortedException rejected = assertThrows(
                AgentExecutionAbortedException.class, () -> invoker.invokeDirect("probeBad"));
        assertEquals(AgentAbortReason.TOOL_NOT_FOUND, rejected.reason());
        assertEquals("good", invoker.invokeDirect("probeStillGood"));
        assertEquals(1, probe.runs.get());
    }

    @Test
    void runnersCallInvokerInsteadOfToolBeans() {
        StaffReActRunner staff = new StaffReActRunner(runnerInvoker, new AgentHarnessProperties());
        when(runnerInvoker.invokeDirect("createArchiveDraft")).thenReturn("draft");
        staff.run(
                new AgentChatCommand("t", "o", "s", "p", "sess", "建档", AgentCapability.CREATE_ARCHIVE.name(), null, null, List.of()),
                "sess",
                List.of(),
                "患者",
                null,
                AgentCapability.CREATE_ARCHIVE);
        verify(runnerInvoker).invokeDirect("createArchiveDraft");

        when(patientAgent.getIfAvailable()).thenReturn(null);
        HealthUnderstandingService understandingService = org.mockito.Mockito.mock(HealthUnderstandingService.class);
        org.mockito.Mockito.when(understandingService.understand(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.nullable(String.class), org.mockito.ArgumentMatchers.any()))
                .thenAnswer(inv -> HealthUnderstandingFixtures.forMessage(inv.getArgument(0)));
        PatientReActRunner patient = new PatientReActRunner(
                runnerInvoker,
                patientAgent,
                understandingService,
                new com.healix.agent.assistant.evidence.FallbackAnswerBuilder(),
                true);
        AgentExecutionContext ctx = open(AgentTypeEnum.PATIENT, "p1", false, AgentExecutionBudget.forPatient());
        ctx.replaceAllowedTools(Set.of(), Set.of());
        when(runnerInvoker.invokeDirect("getPlanAndGoals")).thenReturn("plan");
        patient.run("a", "p", "t", "家人", true, "今天目标呢", "PLAN", List.of(), null);
        verify(runnerInvoker).invokeDirect("getPlanAndGoals");
    }

    private static AgentToolInvoker invokerOf(Object staff, Object patient, Class<?>... types) {
        List<AgentToolDefinition> definitions = new java.util.ArrayList<>();
        for (Class<?> type : types) {
            AgentTypeEnum agentType = type == PatientProbe.class ? AgentTypeEnum.PATIENT : AgentTypeEnum.CARE_COPILOT;
            AgentToolRegistry.ScanResult result = AgentToolRegistry.scan(
                    List.of(new AgentToolRegistry.ScanTarget(type, agentType)));
            assertEquals(List.of(), result.errors(), result.errors().toString());
            definitions.addAll(result.definitions());
        }
        Object[] beans = patient == null ? new Object[] {staff} : new Object[] {staff, patient};
        return AgentToolInvoker.forTests(AgentToolRegistry.of(definitions), beans);
    }

    private static AgentExecutionContext open(
            AgentTypeEnum agentType, String peopleId, boolean hasImage, AgentExecutionBudget budget) {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(agentType.name())
                .budget(budget)
                .peopleId(peopleId)
                .hasImage(hasImage)
                .sessionId("S"));
    }

    public static class StaffProbe {
        final AtomicInteger runs = new AtomicInteger();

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

        @AgentToolMeta(
                toolCode = "probeNeedPatient",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                requiresPatient = true,
                missingPatientMessage = "ERROR: 未选患者")
        public String probeNeedPatient() {
            runs.incrementAndGet();
            return "ran";
        }

        @AgentToolMeta(
                toolCode = "probeBoom",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeBoom() {
            runs.incrementAndGet();
            throw new BusinessException(422, "13800138000");
        }
    }

    public static class PatientProbe {
        final AtomicInteger runs = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "probePatient",
                agentType = AgentTypeEnum.PATIENT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY,
                dedupe = AgentToolDedupe.SAME_TURN)
        public String probePatient() {
            runs.incrementAndGet();
            return "c-ok";
        }
    }

    public static class InvalidProbe {
        final AtomicInteger runs = new AtomicInteger();

        @AgentToolMeta(
                toolCode = "probeBad",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.BUSINESS_WRITE)
        public String probeBad() {
            runs.incrementAndGet();
            return "bad";
        }

        @AgentToolMeta(
                toolCode = "probeStillGood",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeStillGood() {
            runs.incrementAndGet();
            return "good";
        }
    }
}
