package com.healix.agent.react;

import com.healix.agent.gateway.AgentCapability;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentHarnessProperties;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.agent.harness.StaffReplyStatusRule;
import com.healix.agent.gateway.AgentChatCommand;
import com.healix.agent.gateway.AgentResponse;
import com.healix.agent.llm.LlmClient.ChatTurn;
import com.healix.agent.stream.AgentStreamEvent;
import com.healix.agent.support.AgentReplyPlainText;
import dev.langchain4j.service.Result;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 驾驶舱唯一执行入口。直接工具调用经 {@link AgentToolInvoker}。
 * A6：中断类异常按原因降级，不回落业务问答；自由文本经 {@link StaffReplyStatusRule}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StaffReActRunner {

    private final AgentToolInvoker toolInvoker;
    private final AgentHarnessProperties harnessProperties;

    @Autowired(required = false)
    private StaffCockpitAgent staffCockpitAgent;

    public boolean plannerReady() {
        return staffCockpitAgent != null;
    }

    /**
     * @param forced 芯片硬能力；null 表示软入口
     */
    public AgentResponse run(
            AgentChatCommand cmd,
            String sessionId,
            List<ChatTurn> history,
            String patientDisplayName,
            Consumer<AgentStreamEvent> sink,
            AgentCapability forced) {
        // 软入口带图：统一走自动识单工具
        if (forced == null
                && StringUtils.hasText(cmd.imageBase64())
                && StringUtils.hasText(cmd.peopleId())) {
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "单据自动识别", () -> toolInvoker.invokeDirect("ocrAutoClassify"));
        }
        if (forced != null && forced != AgentCapability.GENERAL_CHAT) {
            return runForced(cmd, sessionId, history, patientDisplayName, sink, forced);
        }
        if (forced == AgentCapability.GENERAL_CHAT) {
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
        }
        // 软入口：有 Planner 则 ReAct；否则不猜意图，只走业务问答
        if (staffCockpitAgent != null) {
            return runPlanner(cmd, sessionId, history, patientDisplayName, sink);
        }
        return invokeNamed(
                cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
    }

    private AgentResponse runForced(
            AgentChatCommand cmd,
            String sessionId,
            List<ChatTurn> history,
            String patientDisplayName,
            Consumer<AgentStreamEvent> sink,
            AgentCapability forced) {
        AgentStreamEvent.safeEmit(sink, AgentStreamEvent.skill(forced.label(), "强制工具"));
        AgentStreamEvent.safeEmit(sink, AgentStreamEvent.progress("开始处理：" + forced.label()));
        return invokeNamed(
                cmd,
                sessionId,
                history,
                patientDisplayName,
                sink,
                forced.label(),
                () -> switch (forced) {
                    case CREATE_ARCHIVE -> toolInvoker.invokeDirect("createArchiveDraft");
                    case CHAT_EXTRACT -> toolInvoker.invokeDirect("extractChatRecords");
                    case CARE_PLAN -> toolInvoker.invokeDirect("carePlanFromChip");
                    case REPORT_SUMMARY -> toolInvoker.invokeDirect("reportSummaryFromChip");
                    case OCR_LAB -> toolInvoker.invokeDirect("ocrLab");
                    case OCR_EXAM -> toolInvoker.invokeDirect("ocrExam");
                    case OCR_MED -> toolInvoker.invokeDirect("ocrMed");
                    default -> "ERROR: 不支持的能力 " + forced.name();
                });
    }

    private AgentResponse invokeNamed(
            AgentChatCommand cmd,
            String sessionId,
            List<ChatTurn> history,
            String patientDisplayName,
            Consumer<AgentStreamEvent> sink,
            String label,
            java.util.concurrent.Callable<String> toolCall) {
        StaffAgentTurnContext.open(cmd, sessionId, history, patientDisplayName, sink);
        try {
            String toolResult = toolCall.call();
            AgentResponse structured = StaffAgentTurnContext.require().consumeStructured();
            if (structured != null) {
                return withSession(sessionId, structured);
            }
            String reply = StringUtils.hasText(toolResult) && toolResult.startsWith("ERROR:")
                    ? toolResult.substring("ERROR:".length()).trim()
                    : (StringUtils.hasText(toolResult) ? toolResult : "未生成结果，请重试。");
            // ERROR 字符串不得视为业务写成功；自由文本再过状态约束
            reply = applyStaffReplyRule(reply);
            return new AgentResponse(
                    sessionId,
                    AgentCapability.GENERAL_CHAT.name(),
                    "GENERAL_CHAT",
                    reply,
                    List.of(),
                    List.of(),
                    null);
        } catch (AgentExecutionAbortedException abort) {
            logAbort(label, abort);
            AgentResponse structured = peekStructured();
            if (structured != null) {
                return withSession(sessionId, structured);
            }
            return abortResponse(sessionId, abort.reason());
        } catch (Exception e) {
            Map<String, Object> fields = new LinkedHashMap<>();
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx != null) {
                fields.putAll(AgentExecutionLog.base(ctx));
            }
            fields.put("label", label);
            fields.put("exceptionClass", e.getClass().getSimpleName());
            fields.put("errorMessage", AgentErrors.sanitizeLogMessage(e.getMessage()));
            AgentExecutionLog.warn("TOOL_NAMED_FAILED", fields);
            AgentExecutionLog.diag("TOOL_NAMED_FAILED", fields, e);
            return new AgentResponse(
                    sessionId,
                    AgentCapability.GENERAL_CHAT.name(),
                    "GENERAL_CHAT",
                    AgentErrors.userText(e, label),
                    List.of(),
                    List.of(),
                    null);
        } finally {
            StaffAgentTurnContext.close();
        }
    }

    private AgentResponse runPlanner(
            AgentChatCommand cmd,
            String sessionId,
            List<ChatTurn> history,
            String patientDisplayName,
            Consumer<AgentStreamEvent> sink) {
        AgentStreamEvent.safeEmit(sink, AgentStreamEvent.skill("智能体", "ReAct 编排"));
        AgentStreamEvent.safeEmit(sink, AgentStreamEvent.progress("正在思考并选择工具…"));
        StaffAgentTurnContext.open(cmd, sessionId, history, patientDisplayName, sink);
        try {
            String executionId = AgentExecutionContext.require().executionId();
            Result<String> result =
                    staffCockpitAgent.handle(executionId, buildEnvelope(cmd, patientDisplayName, history));
            AgentResponse structured = StaffAgentTurnContext.require().consumeStructured();
            if (structured != null) {
                return withSession(sessionId, structured);
            }
            String content = result == null ? null : result.content();
            String reply = StringUtils.hasText(content)
                    ? AgentReplyPlainText.sanitize(content)
                    : "我先记下了。可以继续说明，或点上方能力芯片。";
            reply = applyStaffReplyRule(reply);
            return new AgentResponse(
                    sessionId,
                    AgentCapability.GENERAL_CHAT.name(),
                    "GENERAL_CHAT",
                    reply,
                    List.of(),
                    List.of(),
                    null);
        } catch (AgentExecutionAbortedException abort) {
            logAbort("planner", abort);
            AgentResponse structured = peekStructured();
            if (structured != null) {
                return withSession(sessionId, structured);
            }
            // 中断类不回落 answerGeneralChat（§7.3 / §6.4）
            return abortResponse(sessionId, abort.reason());
        } catch (Exception e) {
            Map<String, Object> fields = new LinkedHashMap<>();
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx != null) {
                fields.putAll(AgentExecutionLog.base(ctx));
            }
            fields.put("exceptionClass", e.getClass().getSimpleName());
            fields.put("errorMessage", AgentErrors.sanitizeLogMessage(e.getMessage()));
            AgentExecutionLog.warn("PLANNER_FAILED", fields);
            AgentExecutionLog.diag("PLANNER_FAILED", fields, e);
            AgentStreamEvent.safeEmit(sink, AgentStreamEvent.progress("编排失败，回落业务问答"));
            StaffAgentTurnContext.close();
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
        } finally {
            if (StaffAgentTurnContext.current() != null) {
                StaffAgentTurnContext.close();
            }
        }
    }

    private String applyStaffReplyRule(String reply) {
        if (harnessProperties != null && !harnessProperties.isStaffReplyRule()) {
            return reply;
        }
        return StaffReplyStatusRule.apply(reply).text();
    }

    private static AgentResponse peekStructured() {
        StaffAgentTurnContext turn = StaffAgentTurnContext.current();
        if (turn == null) {
            return null;
        }
        return turn.consumeStructured();
    }

    private static AgentResponse abortResponse(String sessionId, AgentAbortReason reason) {
        return new AgentResponse(
                sessionId,
                AgentCapability.GENERAL_CHAT.name(),
                "GENERAL_CHAT",
                AgentErrors.abortUserText(reason),
                List.of(),
                List.of(),
                null);
    }

    private static void logAbort(String label, AgentExecutionAbortedException abort) {
        Map<String, Object> fields = new LinkedHashMap<>();
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            fields.putAll(AgentExecutionLog.base(ctx));
        }
        fields.put("label", label);
        fields.put("abortReason", abort.reason() == null ? "" : abort.reason().name());
        fields.put("exceptionClass", abort.getClass().getSimpleName());
        AgentExecutionLog.warn("EXECUTION_ABORTED", fields);
    }

    private static AgentResponse withSession(String sessionId, AgentResponse response) {
        if (response == null) {
            return null;
        }
        if (sessionId != null && sessionId.equals(response.sessionId())) {
            return response;
        }
        return new AgentResponse(
                sessionId,
                response.capability(),
                response.intent(),
                response.reply(),
                response.actions(),
                response.safetyFlags(),
                response.extracted());
    }

    static String buildEnvelope(AgentChatCommand cmd, String patientDisplayName, List<ChatTurn> history) {
        boolean hasPatient = StringUtils.hasText(cmd.peopleId());
        StringBuilder sb = new StringBuilder();
        sb.append("hasPatient=").append(hasPatient ? "yes" : "no").append('\n');
        if (hasPatient) {
            sb.append("peopleId=").append(cmd.peopleId()).append('\n');
            sb.append("patientName=")
                    .append(StringUtils.hasText(patientDisplayName) ? patientDisplayName : "患者")
                    .append('\n');
        }
        sb.append("hasImage=").append(StringUtils.hasText(cmd.imageBase64()) ? "yes" : "no").append('\n');
        if (history != null && !history.isEmpty()) {
            sb.append("recentHistory:\n");
            int from = Math.max(0, history.size() - 4);
            for (int i = from; i < history.size(); i++) {
                ChatTurn turn = history.get(i);
                if (StringUtils.hasText(turn.user())) {
                    sb.append("- user: ").append(trim(turn.user(), 200)).append('\n');
                }
                if (StringUtils.hasText(turn.assistant())) {
                    sb.append("- assistant: ").append(trim(turn.assistant(), 200)).append('\n');
                }
            }
        }
        sb.append("---\n");
        sb.append(cmd.message() == null ? "" : cmd.message().trim());
        return sb.toString();
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
