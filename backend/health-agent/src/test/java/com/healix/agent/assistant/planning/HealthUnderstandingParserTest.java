package com.healix.agent.assistant.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HealthUnderstandingParserTest {

    @Test
    void validTrendDirectionJson() {
        String json =
                """
                {
                  "intentKind": "SINGLE",
                  "topics": ["WEIGHT"],
                  "facets": ["DIRECTION"],
                  "timeRange": "RECENT_7_DAYS",
                  "clarificationRequired": false,
                  "clarificationReason": ""
                }
                """;
        HealthUnderstanding u = HealthUnderstandingParser.parse(json);
        assertEquals(HealthIntentKind.SINGLE, u.intentKind());
        assertEquals(HealthFacet.DIRECTION, u.facets().get(0));
        assertFalse(u.clarificationRequired());
        assertEquals(HealthIntentKind.SINGLE, u.toIntentResult().intentKind());
        assertEquals(HealthFacet.TREND, u.toIntentResult().facets().get(0));
    }

    @Test
    void legacyAnswerRequirementsField_ignored() {
        String json =
                """
                {
                  "intentKind": "SINGLE",
                  "topics": ["WEIGHT"],
                  "facets": ["TREND"],
                  "answerRequirements": ["NOT_A_REAL_REQ"],
                  "timeRange": "RECENT_7_DAYS",
                  "clarificationRequired": false,
                  "clarificationReason": ""
                }
                """;
        HealthUnderstanding u = HealthUnderstandingParser.parse(json);
        assertEquals(HealthIntentKind.SINGLE, u.intentKind());
        assertEquals(HealthFacet.TREND, u.facets().get(0));
    }

    @Test
    void invalidMetric_becomesUnknown() {
        String json =
                """
                {
                  "intentKind": "SINGLE",
                  "topics": ["CHOLESTEROL"],
                  "facets": ["TREND"],
                  "timeRange": "RECENT_7_DAYS",
                  "clarificationRequired": false,
                  "clarificationReason": ""
                }
                """;
        assertEquals(HealthIntentKind.UNKNOWN, HealthUnderstandingParser.parse(json).intentKind());
    }

    @Test
    void missingField_becomesUnknown() {
        String json =
                """
                {
                  "intentKind": "SINGLE",
                  "topics": ["WEIGHT"],
                  "facets": ["TREND"],
                  "clarificationRequired": false,
                  "clarificationReason": ""
                }
                """;
        assertEquals(HealthIntentKind.UNKNOWN, HealthUnderstandingParser.parse(json).intentKind());
    }

    @Test
    void unparsable_becomesUnknown() {
        assertEquals(HealthIntentKind.UNKNOWN, HealthUnderstandingParser.parse("not-json").intentKind());
        assertEquals(HealthIntentKind.UNKNOWN, HealthUnderstandingParser.parse("").intentKind());
        assertEquals(HealthIntentKind.UNKNOWN, HealthUnderstandingParser.parse(null).intentKind());
    }

    @Test
    void markdownFencedJson_ok() {
        String json =
                """
                ```json
                {
                  "intentKind": "SINGLE",
                  "topics": ["WEIGHT"],
                  "facets": ["CURRENT"],
                  "timeRange": "CURRENT",
                  "clarificationRequired": false,
                  "clarificationReason": ""
                }
                ```
                """;
        HealthUnderstanding u = HealthUnderstandingParser.parse(json);
        assertEquals(HealthIntentKind.SINGLE, u.intentKind());
        assertEquals(HealthFacet.CURRENT, u.facets().get(0));
    }
}
