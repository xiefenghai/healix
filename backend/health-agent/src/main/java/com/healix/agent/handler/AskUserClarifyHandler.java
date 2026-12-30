package com.healix.agent.handler;

import com.healix.agent.gateway.AgentAction;
import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 驾驶舱意图澄清：零参工具，按是否已选患者给出可点选的能力选项（TRIGGER_CAPABILITY）。
 * 澄清文案可由 Planner 最终回复覆盖；本 Handler 提供缺省问句与动作。
 */
@Component
public class AskUserClarifyHandler {

    public AgentResponse execute(AgentHandlerContext ctx) {
        AgentChatCommand cmd = ctx.command();
        boolean hasPatient = StringUtils.hasText(cmd.peopleId());
        String peopleId = hasPatient ? cmd.peopleId().trim() : null;
        List<AgentAction> actions = new ArrayList<>(buildActions(hasPatient, peopleId));
        String reply = defaultReply(hasPatient);
        return new AgentResponse(
                ctx.sessionId(),
                AgentCapability.INTENT_CLARIFY.name(),
                "INTENT_CLARIFY",
                reply,
                actions,
                List.of(),
                null);
    }

    /** 供单测与工具侧复用：机构会话 / 患者会话选项集。 */
    public static List<AgentAction> buildActions(boolean hasPatient, String peopleId) {
        List<AgentAction> actions = new ArrayList<>();
        if (hasPatient) {
            actions.add(AgentAction.triggerCapability("整理录入档案", AgentCapability.CHAT_EXTRACT.name(), peopleId));
            actions.add(AgentAction.triggerCapability("生成或修订方案", AgentCapability.CARE_PLAN.name(), peopleId));
            actions.add(AgentAction.triggerCapability("写报告点评", AgentCapability.REPORT_SUMMARY.name(), peopleId));
            actions.add(AgentAction.triggerCapability("只是问答", AgentCapability.GENERAL_CHAT.name(), peopleId));
            return List.copyOf(actions);
        }
        actions.add(AgentAction.triggerCapability("新建患者档案", AgentCapability.CREATE_ARCHIVE.name(), null));
        actions.add(AgentAction.triggerCapability("只是问答", AgentCapability.GENERAL_CHAT.name(), null));
        return List.copyOf(actions);
    }

    public static String defaultReply(boolean hasPatient) {
        if (hasPatient) {
            return "刚才这条我不太确定你想做什么。请点选一项，或再补充一句更明确的指令。";
        }
        return "机构会话下我不太确定你的意图。请点选一项，或先选择患者后再说。";
    }
}
