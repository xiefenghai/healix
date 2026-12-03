package com.healix.agent.assistant.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.healix.agent.llm.LlmClient;
import com.healix.agent.llm.LlmResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class HealthUnderstandingServiceTest {

    @Test
    void llmDisabled_returnsUnknown_noKeywordFallback() {
        LlmClient llm = mock(LlmClient.class);
        when(llm.isEnabled()).thenReturn(false);
        HealthUnderstandingService svc = new HealthUnderstandingService(llm);
        HealthUnderstanding u = svc.understand("最近体重是增加还是减少？", null, List.of());
        assertEquals(HealthIntentKind.UNKNOWN, u.intentKind());
        assertTrue(u.clarificationRequired());
        assertTrue(u.facets().isEmpty());
    }

    @Test
    void llmEmpty_returnsUnknown() {
        LlmClient llm = mock(LlmClient.class);
        when(llm.isEnabled()).thenReturn(true);
        when(llm.chat(eq(HealthUnderstandingService.SCENE), anyString(), anyString(), any()))
                .thenReturn(LlmResponse.disabled());
        HealthUnderstandingService svc = new HealthUnderstandingService(llm);
        HealthUnderstanding u = svc.understand("最近体重有什么变化？", null, List.of());
        assertEquals(HealthIntentKind.UNKNOWN, u.intentKind());
    }

    @Test
    void llmValidJson_parses() {
        LlmClient llm = mock(LlmClient.class);
        when(llm.isEnabled()).thenReturn(true);
        String json =
                """
                {"intentKind":"SINGLE","topics":["WEIGHT"],"facets":["DIRECTION"],"timeRange":"RECENT_7_DAYS","clarificationRequired":false,"clarificationReason":""}
                """;
        when(llm.chat(eq(HealthUnderstandingService.SCENE), anyString(), anyString(), any()))
                .thenReturn(LlmResponse.of(json));
        HealthUnderstandingService svc = new HealthUnderstandingService(llm);
        HealthUnderstanding u = svc.understand("最近体重是增加还是减少？", null, List.of());
        assertEquals(HealthIntentKind.SINGLE, u.intentKind());
        assertEquals(HealthFacet.DIRECTION, u.facets().get(0));
    }
}
