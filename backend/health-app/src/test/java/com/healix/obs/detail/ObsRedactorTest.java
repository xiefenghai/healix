package com.healix.obs.detail;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObsRedactorTest {

    @Test
    void keepsWhitelistDropsForbidden() {
        Map<String, String> out = ObsRedactor.filterSpanAttributes(Map.of(
                "via", "DIRECT",
                "prompt", "x",
                "reasoning", "y",
                "a6Kind", "BUSINESS"));
        assertEquals(Map.of("via", "DIRECT", "a6Kind", "BUSINESS"), out);
    }

    @Test
    void eventCategoryWhitelist() {
        assertTrue(ObsRedactor.allowedEventCategory("SECURITY_BLOCK"));
        assertFalse(ObsRedactor.allowedEventCategory("RAW_PROMPT"));
    }
}
