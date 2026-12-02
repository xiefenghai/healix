package com.healix.agent.assistant.react;

import com.healix.agent.assistant.AssistantContextBuilder;
import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.enums.AssistantIntentEnum;
import com.healix.core.assistant.support.AssistantConstants;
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

    @Tool("""
            查询当前就诊人近期体征趋势与最新值（体重/血压/血糖等）。
            用户问身体状况、指标、血压、血糖、体重、趋势时调用。
            """)
    public String getVitalTrends() {
        return loadAndSummarize("getVitalTrends", AssistantIntentEnum.STATUS, "TREND", "INSIGHT", "PROFILE");
    }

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

    @Tool("""
            查询当前就诊人是否已入组（在管/自用）及基础称呼信息。
            """)
    public String getServiceMode() {
        return loadAndSummarize("getServiceMode", AssistantIntentEnum.SERVICE, "SERVICE", "PROFILE");
    }

    private String loadAndSummarize(String toolName, AssistantIntentEnum intent, String... sliceCodes) {
        PatientAssistantTurnContext turn = PatientAssistantTurnContext.require();
        turn.trace(toolName);
        turn.progress(progressLabel(toolName));
        try {
            AssistantFactSheet built =
                    contextBuilder.build(turn.accountId(), turn.peopleId(), intent);
            turn.mergeSheet(built);
            return summarizeSlices(built, sliceCodes);
        } catch (Exception e) {
            log.warn("patient tool {} failed: {}", toolName, e.getMessage());
            return "ERROR: 暂时取不到数据，请稍后重试。";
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
