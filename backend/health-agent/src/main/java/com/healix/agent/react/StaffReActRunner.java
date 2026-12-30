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
import com.healix.agent.observation.stageio.AgentStage;
import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.StageIoPayloads;
import com.healix.agent.observation.stageio.StageIoStatus;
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
        long planStart = System.currentTimeMillis();
        boolean plannerReady = staffCockpitAgent != null;
        String route;
        // 软入口带图：统一走自动识单工具
        if (forced == null
                && StringUtils.hasText(cmd.imageBase64())
                && StringUtils.hasText(cmd.peopleId())) {
            route = "SOFT_IMAGE_OCR";
            capturePlanner(cmd, forced, route, patientDisplayName, plannerReady, planStart);
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "单据自动识别", () -> toolInvoker.invokeDirect("ocrAutoClassify"));
        }
        if (forced != null && forced != AgentCapability.GENERAL_CHAT) {
            route = "FORCED_" + forced.name();
            capturePlanner(cmd, forced, route, patientDisplayName, plannerReady, planStart);
            return runForced(cmd, sessionId, history, patientDisplayName, sink, forced);
        }
        if (forced == AgentCapability.GENERAL_CHAT) {
            route = "FORCED_GENERAL_CHAT";
            capturePlanner(cmd, forced, route, patientDisplayName, plannerReady, planStart);
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
        }
        // 软入口：有 Planner 则 ReAct；否则不猜意图，只走业务问答
        if (plannerReady) {
            route = "SOFT_REACT_PLANNER";
            capturePlanner(cmd, forced, route, patientDisplayName, true, planStart);
            return runPlanner(cmd, sessionId, history, patientDisplayName, sink);
        }
        route = "SOFT_GENERAL_CHAT_NO_PLANNER";
        capturePlanner(cmd, forced, route, patientDisplayName, false, planStart);
        return invokeNamed(
                cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
    }

    private static void capturePlanner(
            AgentChatCommand cmd,
            AgentCapability forced,
            String route,
            String patientDisplayName,
            boolean plannerReady,
            long startedAtMs) {
        AgentStageIo.record(
                AgentStage.PLANNER,
                StageIoPayloads.mapOf(
                        "userMessage", cmd == null ? null : cmd.message(),
                        "capabilityHint", cmd == null ? null : cmd.capabilityHint(),
                        "peopleId", cmd == null ? null : cmd.peopleId(),
                        "hasImage", cmd != null && StringUtils.hasText(cmd.imageBase64()),
                        "forced", forced == null ? null : forced.name()),
                StageIoPayloads.mapOf(
                        "route", route,
                        "patientDisplayName", patientDisplayName,
                        "plannerReady", plannerReady),
                StageIoStatus.OK,
                route,
                startedAtMs,
                null,
                Map.of());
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
        long toolStart = System.currentTimeMillis();
        try {
            String toolResult = toolCall.call();
            AgentStageIo.record(
                    AgentStage.PREFETCH,
                    StageIoPayloads.mapOf("label", label, "mode", "DIRECT_TOOL"),
                    StageIoPayloads.mapOf(
                            "toolResultPreview", trim(toolResult, 800),
                            "toolResultChars", toolResult == null ? 0 : toolResult.length()),
                    StringUtils.hasText(toolResult) && toolResult.startsWith("ERROR:")
                            ? StageIoStatus.FAIL
                            : StageIoStatus.OK,
                    label,
                    toolStart,
                    null,
                    Map.of());
            AgentResponse structured = StaffAgentTurnContext.require().consumeStructured();
            if (structured != null) {
                captureGuardSkipped("STRUCTURED_TOOL_RESULT");
                return withSession(sessionId, structured);
            }
            String reply = StringUtils.hasText(toolResult) && toolResult.startsWith("ERROR:")
                    ? toolResult.substring("ERROR:".length()).trim()
                    : (StringUtils.hasText(toolResult) ? toolResult : "未生成结果，请重试。");
            // ERROR 字符串不得视为业务写成功；自由文本再过状态约束
            reply = applyStaffReplyRuleCaptured(reply);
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
            AgentStageIo.record(
                    AgentStage.PREFETCH,
                    StageIoPayloads.mapOf("label", label, "mode", "DIRECT_TOOL"),
                    StageIoPayloads.mapOf(
                            "aborted", true,
                            "abortReason", abort.reason() == null ? null : abort.reason().name()),
                    StageIoStatus.BLOCKED,
                    abort.reason() == null ? "ABORTED" : abort.reason().name(),
                    toolStart,
                    null,
                    Map.of());
            AgentResponse structured = peekStructured();
            if (structured != null) {
                captureGuardSkipped("STRUCTURED_AFTER_ABORT");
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
            AgentStageIo.record(
                    AgentStage.PREFETCH,
                    StageIoPayloads.mapOf("label", label, "mode", "DIRECT_TOOL"),
                    StageIoPayloads.mapOf(
                            "exceptionClass", e.getClass().getSimpleName(),
                            "errorMessage", AgentErrors.sanitizeLogMessage(e.getMessage())),
                    StageIoStatus.ERROR,
                    e.getClass().getSimpleName(),
                    toolStart,
                    null,
                    Map.of());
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
        long modelStart = System.currentTimeMillis();
        try {
            String executionId = AgentExecutionContext.require().executionId();
            String envelope = buildEnvelope(cmd, patientDisplayName, history);
            AgentStageIo.record(
                    AgentStage.MODEL_INPUT,
                    StageIoPayloads.mapOf(
                            "executionId", executionId,
                            "envelopeSent", true,
                            "envelope", envelope,
                            "historyTurns", history == null ? 0 : history.size()),
                    StageIoPayloads.mapOf("note", "payload actually sent to staffCockpitAgent.handle()"),
                    StageIoStatus.OK,
                    null,
                    modelStart,
                    null,
                    Map.of());
            Result<String> result = staffCockpitAgent.handle(executionId, envelope);
            String content = result == null ? null : result.content();
            AgentStageIo.record(
                    AgentStage.MODEL_OUTPUT,
                    StageIoPayloads.mapOf("rawModelResponse", content, "modelCalled", true),
                    StageIoPayloads.mapOf(
                            "parsedDraft",
                            StringUtils.hasText(content) ? AgentReplyPlainText.sanitize(content) : null,
                            "modelUsed", StringUtils.hasText(content)),
                    StageIoStatus.OK,
                    StringUtils.hasText(content) ? "MODEL" : "EMPTY",
                    modelStart,
                    null,
                    Map.of());
            AgentResponse structured = StaffAgentTurnContext.require().consumeStructured();
            if (structured != null) {
                captureGuardSkipped("STRUCTURED_PLANNER_RESULT");
                // 澄清回合：保留工具给出的点选 actions，允许模型最终文案覆盖默认问句
                if (AgentCapability.INTENT_CLARIFY.name().equals(structured.capability())
                        && StringUtils.hasText(content)) {
                    String clarifyReply = AgentReplyPlainText.sanitize(content);
                    if (StringUtils.hasText(clarifyReply)) {
                        clarifyReply = applyStaffReplyRuleCaptured(clarifyReply);
                        return withSession(
                                sessionId,
                                new AgentResponse(
                                        sessionId,
                                        structured.capability(),
                                        structured.intent(),
                                        clarifyReply,
                                        structured.actions(),
                                        structured.safetyFlags(),
                                        structured.extracted()));
                    }
                }
                return withSession(sessionId, structured);
            }
            String reply = StringUtils.hasText(content)
                    ? AgentReplyPlainText.sanitize(content)
                    : "我先记下了。可以继续说明，或点上方能力芯片。";
            reply = applyStaffReplyRuleCaptured(reply);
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
            AgentStageIo.record(
                    AgentStage.MODEL_OUTPUT,
                    StageIoPayloads.mapOf("modelCalled", true, "aborted", true),
                    StageIoPayloads.mapOf(
                            "abortReason", abort.reason() == null ? null : abort.reason().name()),
                    StageIoStatus.BLOCKED,
                    abort.reason() == null ? "ABORTED" : abort.reason().name(),
                    modelStart,
                    null,
                    Map.of());
            AgentResponse structured = peekStructured();
            if (structured != null) {
                captureGuardSkipped("STRUCTURED_AFTER_ABORT");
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
            long fbStart = System.currentTimeMillis();
            AgentStageIo.record(
                    AgentStage.FALLBACK,
                    StageIoPayloads.mapOf(
                            "triggered", true,
                            "reason", "PLANNER_FAILED",
                            "exceptionClass", e.getClass().getSimpleName()),
                    StageIoPayloads.mapOf("fallbackTo", "answerGeneralChat"),
                    StageIoStatus.DEGRADED,
                    "PLANNER_FAILED",
                    fbStart,
                    null,
                    Map.of());
            StaffAgentTurnContext.close();
            return invokeNamed(
                    cmd, sessionId, history, patientDisplayName, sink, "业务问答", () -> toolInvoker.invokeDirect("answerGeneralChat"));
        } finally {
            if (StaffAgentTurnContext.current() != null) {
                StaffAgentTurnContext.close();
            }
        }
    }

    private String applyStaffReplyRuleCaptured(String reply) {
        long t0 = System.currentTimeMillis();
        if (harnessProperties != null && !harnessProperties.isStaffReplyRule()) {
            AgentStageIo.record(
                    AgentStage.GUARD,
                    StageIoPayloads.mapOf("ruleEnabled", false, "inputText", reply),
                    StageIoPayloads.mapOf("outcome", "SKIPPED", "outputText", reply),
                    StageIoStatus.SKIPPED,
                    "STAFF_REPLY_RULE_OFF",
                    t0,
                    null,
                    Map.of());
            return reply;
        }
        var ruled = StaffReplyStatusRule.apply(reply);
        String out = ruled.text();
        AgentStageIo.record(
                AgentStage.GUARD,
                StageIoPayloads.mapOf("ruleEnabled", true, "inputText", reply),
                StageIoPayloads.mapOf(
                        "outcome", "APPLIED",
                        "outputText", out,
                        "changed", reply == null ? out != null : !reply.equals(out)),
                StageIoStatus.OK,
                "STAFF_REPLY_STATUS_RULE",
                t0,
                null,
                Map.of());
        return out;
    }

    private static void captureGuardSkipped(String reason) {
        AgentStageIo.record(
                AgentStage.GUARD,
                StageIoPayloads.mapOf("skipped", true, "reason", reason),
                StageIoPayloads.mapOf("outcome", "SKIPPED", "reason", reason),
                StageIoStatus.SKIPPED,
                reason,
                System.currentTimeMillis(),
                null,
                Map.of());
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
