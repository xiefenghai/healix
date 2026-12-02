package com.healix.agent.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.common.exception.BusinessException;
import com.healix.common.exception.UnauthorizedException;
import java.lang.reflect.InvocationTargetException;
import org.junit.jupiter.api.Test;

/** H7：四类异常解包与分类；不安全消息被拦。 */
class AgentErrorsTest {

    @Test
    void unwrapsInvocationTargetAndClassifiesAbort() {
        AgentExecutionAbortedException abort =
                new AgentExecutionAbortedException(AgentAbortReason.TOOL_CALLS, "TOOL_CALLS");
        Throwable wrapped = new InvocationTargetException(abort);
        AgentErrors.Classified c = AgentErrors.classify(wrapped);
        assertEquals(AgentErrors.Kind.ABORT, c.kind());
        assertEquals(AgentAbortReason.TOOL_CALLS, c.abortReason());
    }

    @Test
    void permissionAndBusinessAndUnknown() {
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new UnauthorizedException("no")).kind());
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new BusinessException(403, "forbidden")).kind());
        assertEquals(
                AgentErrors.Kind.PERMISSION,
                AgentErrors.classify(new BusinessException(401, "unauth")).kind());
        assertEquals(
                AgentErrors.Kind.BUSINESS,
                AgentErrors.classify(new BusinessException(422, "患者未入组")).kind());
        assertEquals(AgentErrors.Kind.UNKNOWN, AgentErrors.classify(new IllegalStateException("boom")).kind());
    }

    @Test
    void toolResultSafeBusinessKeepsMessage() {
        assertEquals("ERROR: 患者未入组", AgentErrors.toolResult(new BusinessException(422, "患者未入组"), "查询"));
    }

    @Test
    void toolResultBlocksSqlAndStack() {
        String r = AgentErrors.toolResult(
                new BusinessException(500, "Duplicate entry for key"), "查询");
        assertTrue(r.contains("暂时没有完成"));
        assertFalse(r.contains("Duplicate"));
        String stack = AgentErrors.toolResult(
                new RuntimeException("at com.healix.Foo.java:12"), "查询");
        assertTrue(stack.contains("暂时没有完成"));
    }

    @Test
    void toolResultRethrowsAbort() {
        AgentExecutionAbortedException abort =
                new AgentExecutionAbortedException(AgentAbortReason.DEADLINE, "DEADLINE");
        assertThrows(AgentExecutionAbortedException.class, () -> AgentErrors.toolResult(abort, "x"));
    }

    @Test
    void abortUserTextsFollowDesign() {
        assertEquals(AgentErrors.STAFF_CONTEXT, AgentErrors.abortUserText(AgentAbortReason.CONTEXT_MISSING));
        assertEquals(AgentErrors.STAFF_DEADLINE, AgentErrors.abortUserText(AgentAbortReason.DEADLINE));
        assertEquals(AgentErrors.STAFF_CLIENT_GONE, AgentErrors.abortUserText(AgentAbortReason.SSE_TIMEOUT));
        assertEquals(AgentErrors.STAFF_ABORT_GENERIC, AgentErrors.abortUserText(AgentAbortReason.TOOL_CALLS));
        assertEquals(
                AgentErrors.PATIENT_UNAVAILABLE,
                AgentErrors.abortUserTextPatient(AgentAbortReason.CONTEXT_MISMATCH));
    }

    @Test
    void sanitizeCauseChainDoesNotLeakPhone() {
        RuntimeException root = new RuntimeException("手机号 13800138000 泄露");
        Exception wrap = new Exception("outer", root);
        String chain = AgentErrors.sanitizeCauseChain(wrap);
        assertTrue(chain.contains("RuntimeException"));
        assertFalse(chain.contains("13800138000"));
        assertTrue(chain.contains("REDACTED_PHONE") || !chain.contains("138"));
    }
}
