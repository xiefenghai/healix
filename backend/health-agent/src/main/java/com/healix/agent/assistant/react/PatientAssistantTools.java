package com.healix.agent.assistant.react;

import com.healix.agent.assistant.AssistantContextBuilder;
import com.healix.agent.assistant.ToolCallFactContribution;
import com.healix.agent.assistant.ToolCallFactContributionFactory;
import com.healix.agent.harness.AgentToolCategory;
import com.healix.agent.harness.AgentToolDedupe;
import com.healix.agent.harness.AgentToolEffect;
import com.healix.agent.harness.AgentToolMeta;
import com.healix.core.agent.enums.AgentTypeEnum;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.List;
import dev.langchain4j.agent.tool.Tool;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * C 端健康助手只读工具：委托 {@link AssistantContextBuilder}，强制当前就诊人隔离，不写库。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PatientAssistantTools {

    private final AssistantContextBuilder contextBuilder;

    @AgentToolMeta(
            toolCode = "listCapabilities",
            agentType = AgentTypeEnum.PATIENT,
            category = AgentToolCategory.READ,
            effect = AgentToolEffect.READ_ONLY,
            dedupe = AgentToolDedupe.SAME_TURN)
    @Tool("""
            说明助手能看哪些个人记录/能做什么（能力清单）。
            用户问「能看什么记录」「你可以做什么」「支持哪些」时优先调用。
            """)
    public String listCapabilities() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        turn.trace("listCapabilities");
        turn.progress("正在整理我能帮你看的内容…");
        StringBuilder sb = new StringBuilder();
        sb.append("能力清单（仅当前就诊人本人数据）：\n");
        sb.append("· 身体指标：体重、血压、血糖及近期趋势\n");
        sb.append("· 生活相关：饮食/饮水/睡眠/运动/心情（引导去对应记录页查看详情）\n");
        sb.append("· 用药打卡进度说明（只读进度，不做任何改药建议）\n");
        if (turn.inCare()) {
            sb.append("· 今日方案任务与健康目标进度（已入组）\n");
            sb.append("服务模式：已入组（在管）\n");
        } else {
            sb.append("服务模式：未入组（自用）；无机构方案进度\n");
        }
        sb.append("边界：不做疾病判断，不编造未记录数据；需要人工时请联系健管师或线下就医。");
        return sb.toString();
    }

    @AgentToolMeta(
            toolCode = "getVitalTrends",
            agentType = AgentTypeEnum.PATIENT,
            category = AgentToolCategory.READ,
            effect = AgentToolEffect.READ_ONLY,
            dedupe = AgentToolDedupe.SAME_TURN)
    @Tool("""
            查询当前就诊人近期体征趋势与最新值（体重/血压/血糖等）。
            用户问身体状况、指标、血压、血糖、体重、趋势时调用。
            """)
    public String getVitalTrends() {
        // 摘要只暴露 TREND(+PROFILE)：INSIGHT 可含过时 METRIC_SPARSE，与本轮 TREND 矛盾时会污染模型回答。
        // Contribution 白名单本就只有 TREND；摘要口径与之对齐。
        return loadAndSummarize("getVitalTrends", AssistantIntentEnum.STATUS, "TREND", "PROFILE");
    }

    @AgentToolMeta(
            toolCode = "getPlanAndGoals",
            agentType = AgentTypeEnum.PATIENT,
            category = AgentToolCategory.READ,
            effect = AgentToolEffect.READ_ONLY,
            dedupe = AgentToolDedupe.SAME_TURN)
    @Tool("""
            查询已入组就诊人的健康目标与今日方案打卡进度。
            未入组时会返回说明。用户问目标、方案、打卡、今日任务时调用。
            """)
    public String getPlanAndGoals() {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        if (!turn.inCare()) {
            turn.trace("getPlanAndGoals");
            return "当前就诊人未入组，没有机构健康管理方案或目标进度。可引导去了解健管服务，或先记录体重/血压等。";
        }
        return loadAndSummarize("getPlanAndGoals", AssistantIntentEnum.PLAN, "GOALS", "PLAN_TODAY", "PROFILE");
    }

    @AgentToolMeta(
            toolCode = "getServiceMode",
            agentType = AgentTypeEnum.PATIENT,
            category = AgentToolCategory.READ,
            effect = AgentToolEffect.READ_ONLY,
            dedupe = AgentToolDedupe.SAME_TURN)
    @Tool("""
            查询当前就诊人是否已入组（在管/自用）及基础称呼信息。
            """)
    public String getServiceMode() {
        return loadAndSummarize("getServiceMode", AssistantIntentEnum.SERVICE, "SERVICE", "PROFILE");
    }

    /**
     * 执行顺序：nextCallId → trace → build → mergeSheet → tryBuildContribution → summarize →
     * <b>仅成功返回前</b> registerFactContribution（观测/审计）。
     *
     * <p>任一阶段抛错 → 返回 ERROR 字符串且不登记贡献。DEDUPED：方法体不进入，无新 callId、无登记。
     */
    private String loadAndSummarize(String toolName, AssistantIntentEnum intent, String... sliceCodes) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        String callId = turn.nextCallId();
        turn.trace(toolName);
        turn.progress(progressLabel(toolName));
        try {
            AssistantFactSheet built =
                    contextBuilder.build(turn.accountId(), turn.peopleId(), intent);
            turn.mergeSheet(built);
            List<String> allowed = ToolCallFactContributionFactory.allowedSliceCodesForTool(toolName);
            ToolCallFactContribution contribution =
                    ToolCallFactContributionFactory.tryBuildContribution(callId, toolName, allowed, built);
            String summary = summarizeSlices(built, sliceCodes);
            // 仅工具成功返回摘要时登记；失败/异常路径不登记
            if (contribution != null) {
                if (!turn.registerFactContribution(contribution)) {
                    log.warn("contribution register rejected tool={} callId={}", toolName, callId);
                }
            } else {
                log.warn("contribution build failed tool={} callId={}", toolName, callId);
            }
            return summary;
        } catch (com.healix.agent.harness.AgentExecutionAbortedException abort) {
            throw abort;
        } catch (Exception e) {
            // 不登记贡献（即使 merge 已发生）。
            // A6：BUSINESS → ERROR 字符串（预拉可继续）；PERMISSION / UNKNOWN → 原样抛出，
            // 供 DIRECT 预拉按 Kind 停机；MODEL 路径仍由 Invoker 内 toolResult 转安全文案。
            com.healix.agent.harness.AgentErrors.Classified classified =
                    com.healix.agent.harness.AgentErrors.classify(e);
            if (classified.kind() == com.healix.agent.harness.AgentErrors.Kind.PERMISSION
                    || classified.kind() == com.healix.agent.harness.AgentErrors.Kind.UNKNOWN) {
                Throwable root = classified.root() != null ? classified.root() : e;
                if (root instanceof RuntimeException runtime) {
                    throw runtime;
                }
                throw new IllegalStateException(root);
            }
            return com.healix.agent.harness.AgentErrors.toolResult(e, "取数据");
        }
    }

    private static String summarizeSlices(AssistantFactSheet sheet, String... codes) {
        if (sheet == null || sheet.getSlices() == null || sheet.getSlices().isEmpty()) {
            return "暂无可用个人记录切片。";
        }
        StringBuilder sb = new StringBuilder();
        for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
            if (slice == null || !matchCode(slice.getCode(), codes)) {
                continue;
            }
            sb.append('[').append(slice.getCode()).append(' ');
            sb.append(slice.getStatus() == null ? "?" : slice.getStatus()).append("]\n");
            if (!AssistantConstants.STATUS_OK.equals(slice.getStatus())) {
                if (AssistantConstants.STATUS_EMPTY.equals(slice.getStatus())) {
                    sb.append("· （空）还没有这类记录\n");
                } else if (AssistantConstants.STATUS_SKIPPED.equals(slice.getStatus())) {
                    sb.append("· （跳过）当前服务模式不适用\n");
                } else {
                    sb.append("· （异常）暂时取不到\n");
                }
                continue;
            }
            if (slice.getFacts() == null) {
                continue;
            }
            int n = 0;
            for (EvidenceFact f : slice.getFacts()) {
                if (f == null || !StringUtils.hasText(f.value())) {
                    continue;
                }
                if (++n > 12) {
                    sb.append("· …\n");
                    break;
                }
                sb.append("· ")
                        .append(StringUtils.hasText(f.label()) ? f.label() : "记录")
                        .append("：")
                        .append(f.value());
                if (StringUtils.hasText(f.unit())) {
                    sb.append(f.unit());
                }
                if (f.observedAt() != null) {
                    sb.append("（").append(f.observedAt().toLocalDate()).append('）');
                }
                sb.append('\n');
            }
        }
        String out = sb.toString().trim();
        return StringUtils.hasText(out) ? out : "暂无匹配的个人记录。";
    }

    private static String progressLabel(String toolName) {
        return switch (toolName) {
            case "getVitalTrends" -> "正在查看你的体征记录…";
            case "getPlanAndGoals" -> "正在查看方案与目标进度…";
            case "getServiceMode" -> "正在确认在管状态…";
            default -> "正在查看你的记录…";
        };
    }

    private static boolean matchCode(String code, String... codes) {
        if (codes == null || codes.length == 0) {
            return true;
        }
        if (!StringUtils.hasText(code)) {
            return false;
        }
        for (String c : codes) {
            if (code.equalsIgnoreCase(c)) {
                return true;
            }
        }
        return false;
    }
}
