package com.healix.obs.stageio;

import com.healix.agent.observation.stageio.IoCaptureLevel;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StageIoRedactorTest {

    @Test
    void stripsSecretsAlways() {
        String json = StageIoRedactor.toJson(
                Map.of("apiKey", "sk-secret", "ok", "v"), IoCaptureLevel.FULL_DETAIL);
        assertTrue(json.contains("***"));
        assertFalse(json.contains("sk-secret"));
    }

    @Test
    void redacted_keepsLongEnvelope_notWipedByLogSanitizer() {
        String envelope = "inCare=yes\nauthorizedFacts:\n- factId=goal.x.current value=89 unit=kg\n".repeat(40);
        String json = StageIoRedactor.toJson(
                Map.of("envelopeSent", true, "envelope", envelope), IoCaptureLevel.REDACTED_DETAIL);
        assertTrue(json.contains("authorizedFacts"));
        assertTrue(json.contains("89"));
        assertFalse(json.contains("\"envelope\":\"\""));
    }

    @Test
    void masksPhoneInBody() {
        String json = StageIoRedactor.toJson(
                Map.of("userContent", "联系我 18758211306"), IoCaptureLevel.REDACTED_DETAIL);
        assertTrue(json.contains("187****1306"));
        assertFalse(json.contains("18758211306"));
    }
}
