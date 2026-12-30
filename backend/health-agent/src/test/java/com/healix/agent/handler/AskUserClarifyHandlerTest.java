package com.healix.agent.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.healix.agent.gateway.AgentAction;
import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import java.util.List;
import org.junit.jupiter.api.Test;

class AskUserClarifyHandlerTest {

    private final AskUserClarifyHandler handler = new AskUserClarifyHandler();

    @Test
    void patientSessionOffersExtractPlanReportAndChat() {
        List<AgentAction> actions = AskUserClarifyHandler.buildActions(true, "p1");
        assertEquals(4, actions.size());
        assertEquals("TRIGGER_CAPABILITY", actions.get(0).type());
        assertEquals(AgentCapability.CHAT_EXTRACT.name(), actions.get(0).path());
        assertEquals("p1", actions.get(0).peopleId());
        assertEquals(AgentCapability.CARE_PLAN.name(), actions.get(1).path());
        assertEquals(AgentCapability.REPORT_SUMMARY.name(), actions.get(2).path());
        assertEquals(AgentCapability.GENERAL_CHAT.name(), actions.get(3).path());
    }

    @Test
    void orgSessionOffersArchiveAndChatOnly() {
        List<AgentAction> actions = AskUserClarifyHandler.buildActions(false, null);
        assertEquals(2, actions.size());
        assertEquals(AgentCapability.CREATE_ARCHIVE.name(), actions.get(0).path());
        assertEquals(AgentCapability.GENERAL_CHAT.name(), actions.get(1).path());
    }

    @Test
    void executeReturnsIntentClarifyCapability() {
        AgentChatCommand cmd = new AgentChatCommand(
                "t1", "o1", "s1", "p1", "sess-1", "帮我处理一下", null, null, null, List.of());
        AgentHandlerContext ctx = new AgentHandlerContext(cmd, "sess-1", List.of(), "张三");
        AgentResponse response = handler.execute(ctx);
        assertEquals(AgentCapability.INTENT_CLARIFY.name(), response.capability());
        assertEquals("INTENT_CLARIFY", response.intent());
        assertTrue(response.reply().contains("不太确定"));
        assertEquals(4, response.actions().size());
    }
}
