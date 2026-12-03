package com.healix.agent.assistant.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.AssistantPromptComposer;
import com.healix.core.assistant.support.AssistantNumbers;
import org.junit.jupiter.api.Test;

class HealthUnderstandingPromptSourceTest {

    @Test
    void hashMatchesActualText_andSeparateFromAnswerPrompt() {
        assertEquals("1.1.0", HealthUnderstandingPrompt.VERSION);
        assertEquals("SYSTEM_PROMPT_V1", HealthUnderstandingPrompt.HASH_SCHEME);
        String hash = AssistantNumbers.sha256Hex(HealthUnderstandingPrompt.TEXT);
        assertEquals(64, hash.length());
        assertEquals(hash, AssistantNumbers.sha256Hex(HealthUnderstandingPrompt.TEXT));
        AssistantPromptComposer answer = new AssistantPromptComposer();
        assertFalse(hash.equals(answer.systemPromptSha256()));
        assertTrue(HealthUnderstandingPrompt.TEXT.contains("只输出一个 JSON"));
        assertFalse(HealthUnderstandingPrompt.TEXT.contains("answerRequirements"));
        assertTrue(HealthUnderstandingPrompt.TEXT.contains("不得输出 peopleId"));
        assertTrue(HealthUnderstandingPrompt.TEXT.contains("最近一次体重是多少"));
        assertTrue(HealthUnderstandingPrompt.TEXT.contains("不得因出现「最近」二字就判成 TREND"));
        assertFalse(HealthUnderstandingPrompt.TEXT.contains("Contribution"));
        assertFalse(HealthUnderstandingPrompt.TEXT.equals(answer.systemPromptText()));
    }
}
