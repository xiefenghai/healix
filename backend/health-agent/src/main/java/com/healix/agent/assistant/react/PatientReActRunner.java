package com.healix.agent.assistant.react;

import com.healix.agent.assistant.ToolCallFactContribution;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.harness.AgentAbortReason;
import com.healix.agent.harness.AgentErrors;
import com.healix.agent.harness.AgentExecutionAbortedException;
import com.healix.agent.harness.AgentExecutionContext;
import com.healix.agent.harness.AgentExecutionLog;
import com.healix.agent.harness.AgentToolInvoker;
import com.healix.agent.llm.LlmClient.ChatTurn;
import com.healix.agent.support.AgentReplyPlainText;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.support.AssistantActionCatalog;
import com.healix.core.assistant.dto.ActionDto;
import dev.langchain4j.service.Result;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * C 端健康助手执行入口：对齐健管端 {@code StaffReActRunner}。
 * A6：中断类不吞为普通失败串；上下文类上抛由 Facade 映射；其他中断走确定性回落。
 */
@Slf4j
@Service
public class PatientReActRunner {

    private final AgentToolInvoker toolInvoker;
    private final ObjectProvider<PatientAssistantAgent> patientAssistantAgent;

    public PatientReActRunner(
            AgentToolInvoker toolInvoker, ObjectProvider<PatientAssistantAgent> patientAssistantAgent) {
        this.toolInvoker = toolInvoker;
        this.patientAssistantAgent = patientAssistantAgent;
    }

    public boolean plannerReady() {
        return patientAssistantAgent.getIfAvailable() != null;
    }

    private PatientAssistantAgent agent() {
        return patientAssistantAgent.getIfAvailable();
    }

    public record RunResult(
            String draft,
            AssistantFactSheet sheet,
            boolean modelUsed,
            List<String> toolTrace,
            AssistantIntentEnum weakIntent,
            List<ActionDto> actions,
            List<ToolCallFactContribution> factContributions) {}

    public RunResult run(
            String accountId,
            String peopleId,
            String tenantId,
            String displayName,
            boolean inCare,
            String userMessage,
            String topicHint,
            List<ChatTurn> history,
            Consumer<String> progressSink) {
        String topic = StringUtils.hasText(topicHint) ? topicHint.trim() : null;
        PatientAssistantTurnContext.open(
                accountId, peopleId, tenantId, displayName, inCare, topic, progressSink);
        try {
            if (progressSink != null) {
                progressSink.accept("正在思考并查看你的记录…");
            }
            if (agent() != null) {
                return runPlanner(userMessage, history, inCare);
            }
            log.warn("[patient-react] planner unavailable, fallback topic={} msg={}", topic, trim(userMessage, 40));
            return runFallback(topic, userMessage, inCare);
        } finally {
            PatientAssistantTurnContext.close();
        }
    }

    private RunResult runPlanner(String userMessage, List<ChatTurn> history, boolean inCare) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        try {
            // topic 芯片：先强制拉对应工具，再让模型基于结果作答（硬数据、软措辞）
            prefetch(turn.topicHint(), userMessage);
            String envelope = buildEnvelope(turn, userMessage, history);
            String executionId = AgentExecutionContext.require().executionId();
            Result<String> result = agent().handle(executionId, envelope);
            String content = result == null ? null : result.content();
            String draft = StringUtils.hasText(content)
                    ? AgentReplyPlainText.sanitize(content)
                    : fallbackText(turn);
            AssistantIntentEnum weak = weakIntentFromTrace(turn.toolTrace(), turn.topicHint());
            return new RunResult(
                    draft,
                    turn.sheet(),
                    true,
                    turn.toolTrace(),
                    weak,
                    AssistantActionCatalog.forIntent(weak.name(), inCare),
                    turn.factContributions());
        } catch (AgentExecutionAbortedException abort) {
            logAbort(abort);
            if (abort.reason() == AgentAbortReason.CONTEXT_MISSING
                    || abort.reason() == AgentAbortReason.CONTEXT_MISMATCH) {
                throw abort;
            }
            // DEADLINE / 预算 / 工具拒绝等：确定性回落，不回落另一路模型问答
            return runFallback(turn.topicHint(), userMessage, inCare);
        } catch (Exception e) {
            Map<String, Object> fields = new LinkedHashMap<>();
            AgentExecutionContext ctx = AgentExecutionContext.current();
            if (ctx != null) {
                fields.putAll(AgentExecutionLog.base(ctx));
            }
            fields.put("exceptionClass", e.getClass().getSimpleName());
            fields.put("errorMessage", AgentErrors.sanitizeLogMessage(e.getMessage()));
            AgentExecutionLog.warn("PATIENT_PLANNER_FAILED", fields);
            AgentExecutionLog.diag("PATIENT_PLANNER_FAILED", fields, e);
            return runFallback(turn.topicHint(), userMessage, inCare);
        }
    }

    private RunResult runFallback(String topic, String userMessage, boolean inCare) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        try {
            prefetch(topic, userMessage);
        } catch (AgentExecutionAbortedException abort) {
            logAbort(abort);
            // 回落预取也被中断：尽量用已有事实
        }
        String draft;
        if (hasOkFacts(turn.sheet())) {
            draft = fallbackText(turn);
        } else {
            try {
                draft = toolInvoker.invokeDirect("listCapabilities");
            } catch (AgentExecutionAbortedException abort) {
                logAbort(abort);
                draft = AgentErrors.PATIENT_UNAVAILABLE;
            }
        }
        AssistantIntentEnum weak = weakIntentFromTrace(turn.toolTrace(), topic);
        return new RunResult(
                draft,
                turn.sheet(),
                false,
                turn.toolTrace(),
                weak,
                AssistantActionCatalog.forIntent(weak.name(), inCare),
                turn.factContributions());
    }

    private static void logAbort(AgentExecutionAbortedException abort) {
        Map<String, Object> fields = new LinkedHashMap<>();
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            fields.putAll(AgentExecutionLog.base(ctx));
        }
        fields.put("abortReason", abort.reason() == null ? "" : abort.reason().name());
        fields.put("exceptionClass", abort.getClass().getSimpleName());
        AgentExecutionLog.warn("EXECUTION_ABORTED", fields);
    }

    /** topic 芯片优先；否则按用户原话轻量选工具，避免无 Planner 时一律落能力清单。 */
    private void prefetch(String topic, String userMessage) {
        AssistantIntentEnum e = AssistantIntentEnum.ofOrNull(topic);
        if (e == null) {
            e = weakIntentFromMessage(userMessage);
        }
        if (e == null) {
            return;
        }
        switch (e) {
            case STATUS, EXERCISE, DIET, SLEEP, MEDICATION -> toolInvoker.invokeDirect("getVitalTrends");
            case GOAL, PLAN -> toolInvoker.invokeDirect("getPlanAndGoals");
            case CAPABILITY, CHITCHAT -> toolInvoker.invokeDirect("listCapabilities");
            case SERVICE -> toolInvoker.invokeDirect("getServiceMode");
            default -> {
                // BLOCKED 等不在此预取
            }
        }
    }

    static AssistantIntentEnum weakIntentFromMessage(String userMessage) {
        if (!StringUtils.hasText(userMessage)) {
            return null;
        }
        String msg = userMessage.trim();
        if (containsAny(msg, "能看什么", "能做什么", "你可以做什么", "支持哪些", "看什么记录", "有哪些能力")) {
            return AssistantIntentEnum.CAPABILITY;
        }
        if (containsAny(msg, "目标", "方案", "今日任务", "打卡进度", "任务完成")) {
            return AssistantIntentEnum.PLAN;
        }
        if (containsAny(msg, "在管", "入组", "健管师", "服务模式")) {
            return AssistantIntentEnum.SERVICE;
        }
        if (containsAny(msg, "血压", "血糖", "体重", "体征", "指标", "趋势", "健康状况", "身体状况", "用药")) {
            return AssistantIntentEnum.STATUS;
        }
        return null;
    }

    private static boolean containsAny(String msg, String... keys) {
        for (String k : keys) {
            if (msg.contains(k)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOkFacts(AssistantFactSheet sheet) {
        if (sheet == null || sheet.getSlices() == null) {
            return false;
        }
        for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
            if (slice == null || !"OK".equals(slice.getStatus()) || slice.getFacts() == null) {
                continue;
            }
            for (var f : slice.getFacts()) {
                if (f != null && StringUtils.hasText(f.value())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String fallbackText(PatientAssistantTurnContext turn) {
        AssistantFactSheet sheet = turn.sheet();
        StringBuilder sb = new StringBuilder();
        int n = 0;
        if (sheet != null) {
            for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
                if (slice == null || !"OK".equals(slice.getStatus()) || slice.getFacts() == null) {
                    continue;
                }
                for (var f : slice.getFacts()) {
                    if (f == null || !StringUtils.hasText(f.value())) {
                        continue;
                    }
                    if (++n > 6) {
                        break;
                    }
                    if (n == 1) {
                        sb.append("根据你目前的记录：\n");
                    }
                    sb.append("· ")
                            .append(StringUtils.hasText(f.label()) ? f.label() : "记录")
                            .append("：")
                            .append(f.value());
                    if (StringUtils.hasText(f.unit())) {
                        sb.append(f.unit());
                    }
                    sb.append('\n');
                }
            }
        }
        if (n == 0) {
            return "还没有足够的个人记录供我参考。去「记录」补几条后，我就能结合你的数据来说明。";
        }
        sb.append("\n以上数字来自你的健康记录。若要更细趋势，可打开健康页查看。");
        return sb.toString().trim();
    }

    static String buildEnvelope(PatientAssistantTurnContext turn, String userMessage, List<ChatTurn> history) {
        StringBuilder sb = new StringBuilder();
        sb.append("inCare=").append(turn.inCare() ? "yes" : "no").append('\n');
        sb.append("peopleId=").append(turn.peopleId()).append('\n');
        sb.append("patientName=")
                .append(StringUtils.hasText(turn.displayName()) ? turn.displayName() : "家人")
                .append('\n');
        if (StringUtils.hasText(turn.topicHint())) {
            sb.append("topicHint=").append(turn.topicHint()).append('\n');
        }
        if (!turn.toolTrace().isEmpty()) {
            sb.append("prefetchedTools=").append(String.join(",", turn.toolTrace())).append('\n');
            sb.append("prefetchedFacts:\n");
            sb.append(summarizeSheetBrief(turn.sheet())).append('\n');
        }
        if (history != null && !history.isEmpty()) {
            sb.append("recentHistory:\n");
            int from = Math.max(0, history.size() - 4);
            for (int i = from; i < history.size(); i++) {
                ChatTurn t = history.get(i);
                if (StringUtils.hasText(t.user())) {
                    sb.append("- user: ").append(trim(t.user(), 200)).append('\n');
                }
                if (StringUtils.hasText(t.assistant())) {
                    sb.append("- assistant: ").append(trim(t.assistant(), 200)).append('\n');
                }
            }
        }
        sb.append("---\n");
        sb.append(userMessage == null ? "" : userMessage.trim());
        return sb.toString();
    }

    private static String summarizeSheetBrief(AssistantFactSheet sheet) {
        if (sheet == null || sheet.getSlices() == null) {
            return "(none)";
        }
        StringBuilder sb = new StringBuilder();
        for (AssistantFactSheet.Slice s : sheet.getSlices()) {
            if (s == null) {
                continue;
            }
            sb.append('[').append(s.getCode()).append(' ').append(s.getStatus()).append("] ");
            int c = s.getFacts() == null ? 0 : s.getFacts().size();
            sb.append(c).append(" facts; ");
        }
        return sb.toString().trim();
    }

    static AssistantIntentEnum weakIntentFromTrace(List<String> trace, String topic) {
        AssistantIntentEnum fromTopic = AssistantIntentEnum.ofOrNull(topic);
        if (fromTopic != null && fromTopic != AssistantIntentEnum.BLOCKED) {
            return fromTopic;
        }
        if (trace == null || trace.isEmpty()) {
            return AssistantIntentEnum.CHITCHAT;
        }
        // 以最后一次工具为准
        String last = trace.get(trace.size() - 1);
        return switch (last) {
            case "listCapabilities" -> AssistantIntentEnum.CAPABILITY;
            case "getVitalTrends" -> AssistantIntentEnum.STATUS;
            case "getPlanAndGoals" -> AssistantIntentEnum.PLAN;
            case "getServiceMode" -> AssistantIntentEnum.SERVICE;
            default -> AssistantIntentEnum.CHITCHAT;
        };
    }

    private static String trim(String text, int max) {
        if (text == null) {
            return "";
        }
        String t = text.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
