package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.AssistantReplyGuard;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.common.exception.BusinessException;
import com.healix.common.exception.UnauthorizedException;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.assistant.support.AssistantConstants;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.Test;

/**
 * A6 异常分类专项回归（AD-FACT-01 Round 2）：确认分类未被 Grounding 改造改写。
 *
 * <p>基准：v1.2 §7.3 / {@link AgentErrors.Kind} = ABORT | PERMISSION | BUSINESS | UNKNOWN。
 * {@code GROUNDING_FAIL} 仅属于 {@link AssistantReplyGuard.Outcome}，不得成为 AgentErrors 类别。
 */
class AgentErrorsA6TaxonomyRegressionTest {

    @Test
    void dbException_isUnknown_notGrounding() {
        AgentErrors.Classified c = AgentErrors.classify(new SQLException("Connection refused"));
        assertEquals(AgentErrors.Kind.UNKNOWN, c.kind());
        assertNotEquals("GROUNDING_FAIL", String.valueOf(c.kind()));
        String tool = AgentErrors.toolResult(new SQLException("Duplicate entry for key 'x'"), "查询");
        assertTrue(tool.contains("暂时没有完成"));
        assertFalse(tool.contains("GROUNDING"));
        assertFalse(tool.contains("Duplicate"));
    }

    @Test
    void permissionDeny_isPermission_notGrounding() {
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new UnauthorizedException("denied")).kind());
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new BusinessException(403, "forbidden")).kind());
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new BusinessException(401, "unauth")).kind());
        assertEquals(AgentErrors.PERMISSION_TOOL, AgentErrors.toolResult(new BusinessException(403, "x"), "读"));
        assertEquals("没有权限执行这个操作。", AgentErrors.userText(new BusinessException(403, "x"), "读"));
        assertFalse(AgentErrors.userText(new BusinessException(403, "x"), "读").contains("GROUNDING"));
    }

    @Test
    void plannerTimeoutDeadline_isAbort_notGrounding() {
        AgentExecutionAbortedException deadline =
                new AgentExecutionAbortedException(AgentAbortReason.DEADLINE, "DEADLINE");
        AgentErrors.Classified c = AgentErrors.classify(deadline);
        assertEquals(AgentErrors.Kind.ABORT, c.kind());
        assertEquals(AgentAbortReason.DEADLINE, c.abortReason());
        assertEquals(AgentErrors.STAFF_DEADLINE, AgentErrors.abortUserText(AgentAbortReason.DEADLINE));
        assertEquals(
                AgentErrors.PATIENT_UNAVAILABLE,
                AgentErrors.abortUserTextPatient(AgentAbortReason.DEADLINE));
        assertFalse(AgentErrors.abortUserText(AgentAbortReason.DEADLINE).contains("GROUNDING"));
    }

    @Test
    void sseTimeoutAndPlannerBudgetAborts_remainAbort() {
        assertEquals(
                AgentErrors.Kind.ABORT,
                AgentErrors.classify(
                                new AgentExecutionAbortedException(AgentAbortReason.SSE_TIMEOUT, "SSE"))
                        .kind());
        assertEquals(
                AgentErrors.Kind.ABORT,
                AgentErrors.classify(
                                new AgentExecutionAbortedException(AgentAbortReason.PLANNER_REQUESTS, "P"))
                        .kind());
        assertEquals(
                AgentErrors.Kind.ABORT,
                AgentErrors.classify(
                                new AgentExecutionAbortedException(AgentAbortReason.TOOL_CALLS, "T"))
                        .kind());
    }

    @Test
    void toolExecutionFailure_businessOrUnknown_notGroundingOrMissingFacts() {
        BusinessException biz = new BusinessException(422, "患者未入组");
        assertEquals(AgentErrors.Kind.BUSINESS, AgentErrors.classify(biz).kind());
        assertEquals("ERROR: 患者未入组", AgentErrors.toolResult(biz, "查询"));

        RuntimeException boom = new RuntimeException("tool boom");
        assertEquals(AgentErrors.Kind.UNKNOWN, AgentErrors.classify(boom).kind());
        String tool = AgentErrors.toolResult(boom, "getVitalTrends");
        assertTrue(tool.startsWith("ERROR:"));
        assertTrue(tool.contains("暂时没有完成"));
        assertFalse(tool.contains("GROUNDING"));
        assertFalse(tool.contains("fact"));
        assertFalse(tool.contains("缺失"));
    }

    @Test
    void timeoutExceptionWrapped_isUnknown_notDeadlineAbortUnlessAborted() {
        // 裸 TimeoutException 不是 AgentExecutionAbortedException → UNKNOWN（非 DEADLINE abort）
        assertEquals(AgentErrors.Kind.UNKNOWN, AgentErrors.classify(new TimeoutException("wait")).kind());
    }

    @Test
    void groundingFailure_remainsGuardOutcome_notAgentErrorsKind() {
        SafetyValidator safety = org.mockito.Mockito.mock(SafetyValidator.class);
        org.mockito.Mockito.when(safety.validate(
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.any(),
                        org.mockito.ArgumentMatchers.anyString()))
                .thenAnswer(inv -> inv.getArgument(2));
        AssistantReplyGuard guard = new AssistantReplyGuard(safety);
        AssistantFactSheet sheet = new AssistantFactSheet();
        AssistantFactSheet.Slice slice = new AssistantFactSheet.Slice();
        slice.setCode("TREND");
        slice.setStatus("OK");
        slice.setFacts(List.of(new EvidenceFact("trend.WEIGHT.latest", "体重", "70", "kg", null, null, null)));
        sheet.getSlices().add(slice);

        AssistantReplyGuard.Result r = guard.validate("t", "p", "体重大概是 88.5 公斤左右。", sheet);
        assertEquals(AssistantReplyGuard.Outcome.GROUNDING_FAIL, r.outcome());
        assertEquals(AssistantConstants.SAFETY_GROUNDING_FAIL, r.safetyAction());

        // AgentErrors 无 GROUNDING 类别；classify 任意 Throwable 不会变成 GROUNDING
        for (Throwable t :
                List.of(
                        new SQLException("x"),
                        new UnauthorizedException("no"),
                        new BusinessException(500, "err"),
                        new RuntimeException("x"),
                        new AgentExecutionAbortedException(AgentAbortReason.FAILED, "F"))) {
            AgentErrors.Kind kind = AgentErrors.classify(t).kind();
            assertTrue(
                    kind == AgentErrors.Kind.ABORT
                            || kind == AgentErrors.Kind.PERMISSION
                            || kind == AgentErrors.Kind.BUSINESS
                            || kind == AgentErrors.Kind.UNKNOWN);
        }
    }

    @Test
    void businessSafeMessage_notRewrittenAsPermissionOrAbort() {
        AgentErrors.Classified c = AgentErrors.classify(new BusinessException(422, "患者未入组"));
        assertEquals(AgentErrors.Kind.BUSINESS, c.kind());
        assertEquals("患者未入组", AgentErrors.userText(new BusinessException(422, "患者未入组"), "查询"));
    }
}
