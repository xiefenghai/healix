package com.healix.agent.assistant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.assistant.react.PatientAssistantTurnContext;
import com.healix.core.assistant.dto.EvidenceFact;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PatientAssistantTurnContextContributionTest {

    @BeforeEach
    void open() {
        PatientAssistantTurnContext.open("a", "p", "t", "名", false, null, null);
    }

    @AfterEach
    void close() {
        PatientAssistantTurnContext.close();
    }

    @Test
    void nextCallId_uniqueInTurn() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        String c1 = turn.nextCallId();
        String c2 = turn.nextCallId();
        String c3 = turn.nextCallId();
        assertEquals("c1", c1);
        assertEquals("c2", c2);
        assertEquals("c3", c3);
        assertFalse(c1.equals(c2));
    }

    @Test
    void register_ok_contribution() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact f = fact("trend.WEIGHT.latest", "70");
        ToolCallFactContribution c = new ToolCallFactContribution(
                "c1", "getVitalTrends", List.of("TREND"), List.of(f.factId()), List.of(f), true);
        assertTrue(turn.registerFactContribution(c));
        assertEquals(1, turn.factContributions().size());
    }

    @Test
    void register_fails_I3_duplicateFactId_noPartial() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact f = fact("trend.WEIGHT.latest", "70");
        ToolCallFactContribution bad = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(f.factId(), f.factId()),
                List.of(f, f),
                true);
        assertFalse(turn.registerFactContribution(bad));
        assertTrue(turn.factContributions().isEmpty());
    }

    @Test
    void register_fails_I1_sizeMismatch_noPartial() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact f = fact("trend.WEIGHT.latest", "70");
        ToolCallFactContribution bad = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(f.factId(), "trend.bp.latest"),
                List.of(f),
                true);
        assertFalse(turn.registerFactContribution(bad));
        assertTrue(turn.factContributions().isEmpty());
    }

    @Test
    void register_fails_I2_orderMismatch_noPartial() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact a = fact("trend.WEIGHT.latest", "70");
        EvidenceFact b = fact("trend.bp.latest", "120/80");
        ToolCallFactContribution bad = new ToolCallFactContribution(
                "c1",
                "getVitalTrends",
                List.of("TREND"),
                List.of(a.factId(), b.factId()),
                List.of(b, a),
                true);
        assertFalse(turn.registerFactContribution(bad));
        assertTrue(turn.factContributions().isEmpty());
    }

    @Test
    void register_sameCallId_twice_rejected() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact f = fact("trend.WEIGHT.latest", "70");
        ToolCallFactContribution c = new ToolCallFactContribution(
                "c1", "getVitalTrends", List.of("TREND"), List.of(f.factId()), List.of(f), true);
        assertTrue(turn.registerFactContribution(c));
        assertFalse(turn.registerFactContribution(c));
        assertEquals(1, turn.factContributions().size());
    }

    @Test
    void register_successFalse_rejected() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        ToolCallFactContribution c = new ToolCallFactContribution(
                "c1", "getVitalTrends", List.of("TREND"), List.of(), List.of(), false);
        assertFalse(turn.registerFactContribution(c));
        assertTrue(turn.factContributions().isEmpty());
    }

    /**
     * Phase 2-B：success=false 不登记；已成功条目不被后续失败登记冲掉。
     */
    @Test
    void successThenSuccessFalse_keepsPriorOnly() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        EvidenceFact f = fact("trend.WEIGHT.latest", "70");
        ToolCallFactContribution ok = new ToolCallFactContribution(
                "c1", "getVitalTrends", List.of("TREND"), List.of(f.factId()), List.of(f), true);
        ToolCallFactContribution fail = new ToolCallFactContribution(
                "c2",
                "getPlanAndGoals",
                List.of("GOALS"),
                List.of("goal.G1.current"),
                List.of(fact("goal.G1.current", "80")),
                false);
        assertTrue(turn.registerFactContribution(ok));
        assertFalse(turn.registerFactContribution(fail));
        assertEquals(1, turn.factContributions().size());
        assertEquals("c1", turn.factContributions().get(0).callId());
        assertTrue(turn.factContributions().get(0).success());
    }

    @Test
    void turnPeopleId_comesFromOpenContext() {
        assertEquals("p", PatientAssistantTurnContext.require().peopleId());
        assertEquals("a", PatientAssistantTurnContext.require().accountId());
    }

    private static EvidenceFact fact(String id, String value) {
        return new EvidenceFact(id, "L", value, null, null, null, null);
    }
}
