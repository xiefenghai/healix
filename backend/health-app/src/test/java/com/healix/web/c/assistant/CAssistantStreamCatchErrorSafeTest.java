package com.healix.web.c.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import com.healix.agent.harness.AgentErrors;
import com.healix.common.exception.BusinessException;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Controller 流式外层 catch 兜底文案（A6）。
 *
 * <p>层级：对 {@link CAssistantController#streamCatchErrorData} 的单元测；
 * 不声称完整 Spring MVC + 真实 SseEmitter 集成。
 */
class CAssistantStreamCatchErrorSafeTest {

    @Test
    void streamCatch_usesAgentErrorsUserText_notRawGetMessage() {
        String raw = "Duplicate entry for key 'uk_x' jdbc:mysql://internal/db";
        BusinessException ex = new BusinessException(500, raw);
        Map<String, Object> data = CAssistantController.streamCatchErrorData(ex);

        assertEquals("ERROR", data.get("code"));
        String msg = String.valueOf(data.get("message"));
        assertEquals(AgentErrors.userText(ex, "助手"), msg);
        assertFalse(msg.contains("Duplicate"));
        assertFalse(msg.contains("jdbc:"));
        assertFalse(msg.equals(raw));
    }

    @Test
    void streamCatch_runtimeException_alsoSanitized() {
        RuntimeException ex = new RuntimeException("at com.healix.Foo.java:12 SQLException boom");
        Map<String, Object> data = CAssistantController.streamCatchErrorData(ex);
        assertEquals("ERROR", data.get("code"));
        assertEquals(AgentErrors.userText(ex, "助手"), data.get("message"));
        assertFalse(String.valueOf(data.get("message")).contains("SQLException"));
    }
}
