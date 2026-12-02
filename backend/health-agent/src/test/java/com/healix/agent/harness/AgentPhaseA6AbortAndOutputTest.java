package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healix.agent.assistant.AssistantReplyGuard;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import com.healix.agent.react.StaffCockpitAgent;
import com.healix.agent.react.StaffReActRunner;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** A6：中断传播、C 接地降级、B 状态约束、日志边界。 */
class AgentPhaseA6AbortAndOutputTest {

    @AfterEach
    void cleanup() {
        AgentExecutionContext current = AgentExecutionContext.current();
        if (current != null && !current.isClosed()) {
            current.closeCompleted();
        }
    }

    @Test
    void directBudgetAbortIsNotWrappedAsBusinessFailure() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("createArchiveDraft"))
                .thenThrow(new AgentExecutionAbortedException(AgentAbortReason.TOOL_CALLS, "TOOL_CALLS"));
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        AgentExecutionContext ctx = openStaff(true, 4);
        AgentResponse response = runner.run(
                cmd("继续"),
                "sess",
                List.of(),
                "患者",
                null,
                AgentCapability.CREATE_ARCHIVE);
        assertEquals(AgentErrors.STAFF_ABORT_GENERIC, response.reply());
        assertFalse(response.reply().startsWith("处理失败："));
        ctx.closeCompleted();
    }

    @Test
    void modelBudgetAbortPropagatesWithReason() {
        Probe probe = new Probe();
        AgentToolInvoker invoker = invoker(probe);
        AgentExecutionContext ctx = openStaff(true, 0);
        ctx.replaceAllowedTools(Set.of("probeModel"), Set.of());
        AgentExecutionAbortedException aborted = assertThrows(
                AgentExecutionAbortedException.class,
                () -> invoker.invokeFromModel(
                        ToolExecutionRequest.builder().name("probeModel").id("t1").arguments("{}").build(),
                        ctx.executionId()));
        assertEquals(AgentAbortReason.TOOL_CALLS, aborted.reason());
        assertEquals(0, probe.modelRuns.get());
        ctx.closeCompleted();
    }

    @Test
    void plannerAbortKeepsReasonAndDoesNotFallbackToGeneralChat() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        StaffCockpitAgent agent = mock(StaffCockpitAgent.class);
        when(agent.handle(anyString(), anyString()))
                .thenThrow(new AgentExecutionAbortedException(AgentAbortReason.DEADLINE, "DEADLINE"));
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        ReflectionTestUtils.setField(runner, "staffCockpitAgent", agent);
        AgentExecutionContext ctx = openStaff(true, 4);
        AgentResponse response = runner.run(cmd("看看今天"), "sess", List.of(), "患者", null, null);
        assertEquals(AgentErrors.STAFF_DEADLINE, response.reply());
        // 不应回落 answerGeneralChat
        org.mockito.Mockito.verify(invoker, org.mockito.Mockito.never()).invokeDirect("answerGeneralChat");
        ctx.closeCompleted();
    }

    @Test
    void clientGoneAbortTextIsFixed() {
        assertEquals(
                AgentErrors.STAFF_CLIENT_GONE, AgentErrors.abortUserText(AgentAbortReason.CLIENT_GONE));
        assertEquals(
                AgentErrors.STAFF_CLIENT_GONE, AgentErrors.abortUserText(AgentAbortReason.SSE_TIMEOUT));
    }

    @Test
    void businessExceptionKeepsBusinessSemantics() {
        String text = AgentErrors.userText(new com.healix.common.exception.BusinessException(422, "患者未入组"), "查询");
        assertEquals("患者未入组", text);
    }

    @Test
    void groundingFailRemainsFailedOutcomeWithoutB3Degrade() {
        // A6：ReplyGuard 仍返回 GROUNDING_FAIL；Facade 走 FAILED+error（B3 降级已隔离）
        SafetyValidator safety = mock(SafetyValidator.class);
        when(safety.validate(any(), any(), anyString())).thenAnswer(inv -> inv.getArgument(2));
        AssistantReplyGuard guard = new AssistantReplyGuard(safety);
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice slice = new AssistantFactSheet.Slice();
        slice.setCode("TREND");
        slice.setStatus("OK");
        slice.setFacts(List.of(new EvidenceFact("weight", "体重", "70", "kg", null, null, null)));
        sheet.getSlices().add(slice);
        AssistantReplyGuard.Result first = guard.validate("t", "p", "体重大概是 88.5 公斤左右。", sheet);
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, first.outcome());
        assertEquals(AssistantConstants.SAFETY_GROUNDING_FAIL, first.safetyAction());
        assertEquals("", first.text());
    }

    @Test
    void staffReplyRuleRewritesFreeTextInRunnerPath() {
        AgentToolInvoker invoker = mock(AgentToolInvoker.class);
        when(invoker.invokeDirect("answerGeneralChat")).thenReturn("我已经帮你更新了患者档案。");
        StaffReActRunner runner = new StaffReActRunner(invoker, new AgentHarnessProperties());
        AgentExecutionContext ctx = openStaff(false, 4);
        ctx.replaceAllowedTools(Set.of("answerGeneralChat"), Set.of("answerGeneralChat"));
        AgentResponse response = runner.run(
                cmd("改一下"),
                "sess",
                List.of(),
                "患者",
                null,
                AgentCapability.GENERAL_CHAT);
        assertEquals(AgentErrors.ACTION_CLAIM_REWRITE, response.reply());
        ctx.closeCompleted();
    }

    @Test
    void handlerTemplateStatusWordsArePreservedByRule() {
        // Handler 模板不经规则；规则本身也不应误伤状态描述
        String template = "请核对无误后点击确认创建。草稿不会自动落库。";
        assertFalse(StaffReplyStatusRule.apply(template).rewritten());
        String ocr = "请在对话中核对后确认入库（不会自动落库）。";
        assertFalse(StaffReplyStatusRule.apply(ocr).rewritten());
    }

    @Test
    void executionCompletedIsNotBusinessWriteProof() {
        // EXECUTION_COMPLETED 只是 Runtime 结束；StaffReplyStatusRule 只看自由文本，
        // 没有结构化结果时完成声明会被替换——此处验证规则本身，而非日志事件。
        assertTrue(StaffReplyStatusRule.apply("我已经提交了随访记录。").rewritten());
    }

    @Test
    void ordinaryLogRedactsSensitiveTokens() {
        assertEquals("[REDACTED]", AgentExecutionLog.redact("jdbc:mysql://secret"));
        assertEquals("[REDACTED]", AgentExecutionLog.redact("请配置 API Key healix.vision"));
        String phone = AgentExecutionLog.redact("联系 13912345678");
        assertTrue(phone.contains("REDACTED_PHONE"));
        assertFalse(AgentErrors.sanitizeCauseChain(new RuntimeException("at com.healix.Foo.java:1"))
                .contains("at com."));
    }

    private static AgentChatCommand cmd(String message) {
        return new AgentChatCommand("t", "o", "s", "p", "sess", message, null, null, null, List.of());
    }

    private static AgentExecutionContext openStaff(boolean enforce, int maxToolCalls) {
        return AgentExecutionContext.open(AgentExecutionContext.builder()
                .agentType(AgentTypeEnum.CARE_COPILOT.name())
                .budget(new AgentExecutionBudget(4, 5, maxToolCalls, 100_000L, 6, 4, 12, enforce))
                .peopleId("p1")
                .sessionId("S"));
    }

    private static AgentToolInvoker invoker(Probe probe) {
        AgentToolRegistry.ScanResult scanned = AgentToolRegistry.scan(
                List.of(new AgentToolRegistry.ScanTarget(Probe.class, AgentTypeEnum.CARE_COPILOT)));
        assertEquals(List.of(), scanned.errors());
        return AgentToolInvoker.forTests(AgentToolRegistry.of(scanned.definitions()), probe);
    }

    static final class Probe {
        final AtomicInteger runs = new AtomicInteger();
        final AtomicInteger modelRuns = new AtomicInteger();

        @com.healix.agent.harness.AgentToolMeta(
                toolCode = "probeOk",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = false,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeOk() {
            runs.incrementAndGet();
            return "ok";
        }

        @dev.langchain4j.agent.tool.Tool("模型")
        @com.healix.agent.harness.AgentToolMeta(
                toolCode = "probeModel",
                agentType = AgentTypeEnum.CARE_COPILOT,
                modelVisible = true,
                category = AgentToolCategory.READ,
                effect = AgentToolEffect.READ_ONLY)
        public String probeModel() {
            modelRuns.incrementAndGet();
            return "model";
        }
    }
}
