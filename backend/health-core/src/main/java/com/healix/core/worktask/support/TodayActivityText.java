package com.healix.core.worktask.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.util.JsonUtils;
import com.healix.core.followup.catalog.FollowupRecordSource;
import com.healix.core.followup.catalog.FollowupRecordType;
import com.healix.core.followup.catalog.FollowupType;
import com.healix.core.worktask.catalog.WorkspaceTaskType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.util.StringUtils;

/** 今日任务与今日记录的分类、摘要文案。 */
public final class TodayActivityText {

    private static final Map<String, String> BLOCKERS = Map.of(
            "NO_TIME", "没时间",
            "FORGOT", "忘记",
            "TOO_HARD", "难度大",
            "DISCOMFORT", "身体不适",
            "NO_MOTIVATION", "缺动力",
            "ENV_LIMIT", "环境限制",
            "OTHER", "其他原因");
    private static final Map<String, String> SATISFACTION =
            Map.of("SATISFIED", "方案满意", "NEUTRAL", "方案满意度一般", "UNSATISFIED", "对方案不满意");
    private static final Map<String, String> LIFESTYLE =
            Map.of("GOOD", "生活习惯执行好", "FAIR", "生活习惯执行一般", "POOR", "生活习惯执行差");
    private static final Map<String, String> MISSED = Map.of(
            "NONE", "无漏服", "RARELY", "很少漏服", "SOMETIMES", "有时漏服", "OFTEN", "经常漏服");
    private static final Map<String, String> EXERCISE = Map.of(
            "CONTACTED", "已联系了解情况", "ADVISED_VISIT", "已建议就医", "VISITED", "患者已就医", "FALSE_ALARM", "核实为误报");
    private static final Map<String, String> SYMPTOM = Map.of(
            "OBSERVE", "继续观察",
            "RETEST", "安排复测",
            "VISIT_CLINIC", "建议门诊就诊",
            "URGENT_REFERRAL", "紧急转诊",
            "ADJUST_PLAN", "调整方案");
    private static final Map<String, String> COMMUNICATION =
            Map.of("ACCEPTED", "患者已接受方案", "NEED_MODIFY", "方案需修改", "NEED_REGENERATE", "方案需重做");

    private TodayActivityText() {}

    public static String category(WorkspaceTaskType type) {
        return switch (type) {
            case METRIC_ALERT, EXERCISE_ALERT, ASSESSMENT_ESCALATION -> "risk";
            case FOLLOW_UP -> "fu";
            case PLAN_CREATE, PLAN_REVIEW, REPORT_REVIEW -> "plan";
            case MED_FEEDBACK, MED_VERIFY -> "med";
            case TEAM_ASSIGN, PROFILE_LINK -> "other";
        };
    }

    /** 开放任务摘要：待确认评估的原始摘要与标签重复，换成可读说明。 */
    public static String taskSummary(String summary, String title, String label, boolean intakeReview) {
        if (intakeReview && (!StringUtils.hasText(summary) || WorkspaceTaskLabels.isIntakeReviewLabel(summary))) {
            return "患者已提交首诊问卷，等待确认";
        }
        if (StringUtils.hasText(summary)) {
            return clip(summary, 200);
        }
        return StringUtils.hasText(title) ? title : label;
    }

    public static String followupCategory(String recordType) {
        return switch (orEmpty(recordType)) {
            case "METRIC_REVIEW", "EXERCISE_REVIEW" -> "risk";
            default -> "fu";
        };
    }

    public static String followupLabel(String recordType, String source, JsonNode content) {
        if (FollowupRecordSource.CHECKIN_MISS.matches(source)) {
            return WorkspaceTaskLabels.CHECKIN_FOLLOWUP_LABEL;
        }
        if (FollowupRecordType.PERIODIC.matches(recordType)) {
            String code = text(content, "followupType");
            if (FollowupType.CODES.contains(code)) {
                return FollowupType.require(code).label();
            }
            if (FollowupRecordSource.MEMBERSHIP_JOIN.matches(source)) {
                return FollowupType.ONBOARDING.label();
            }
        }
        for (FollowupRecordType t : FollowupRecordType.values()) {
            if (t.matches(recordType)) {
                return t.label();
            }
        }
        return "随访";
    }

    /** 把随访表单结论压成一行；没有可用字段时回退原摘要。 */
    public static String followupResult(String recordType, String source, JsonNode content, String fallback) {
        List<String> parts = new ArrayList<>();
        JsonNode section = content == null ? null : content.get("section");
        String code = text(content, "followupType");
        if (FollowupRecordType.METRIC_REVIEW.matches(recordType)) {
            String reason = text(content, "abnormalReason");
            if (!reason.isEmpty()) {
                parts.add("异常原因：" + reason);
            }
        } else if (FollowupRecordType.EXERCISE_REVIEW.matches(recordType)) {
            add(parts, EXERCISE.get(text(content, "disposition")));
            add(parts, text(content, "note"));
        } else if (FollowupType.ONBOARDING.name().equals(code)
                || (code.isEmpty() && FollowupRecordSource.MEMBERSHIP_JOIN.matches(source))) {
            parts.add("已完成首诊评估");
        } else if (section != null && section.isObject()) {
            JsonNode rate = section.get("selfRatePct");
            if (rate != null && rate.isNumber()) {
                parts.add("自评执行 " + rate.asInt() + "%");
            }
            String blocker = BLOCKERS.get(text(section, "mainBlocker"));
            if (blocker != null) {
                parts.add("主因" + blocker);
            }
            add(parts, text(section, "blockerNote"));
            String change = text(section, "planChange");
            if (!change.isEmpty()) {
                parts.add("拟调整：" + change);
            }
            add(parts, SATISFACTION.get(text(section, "planSatisfaction")));
            add(parts, LIFESTYLE.get(text(section, "lifestyleLevel")));
            add(parts, MISSED.get(text(section, "missedDoseFrequency")));
            if (section.path("hasAdverseReaction").asBoolean(false)) {
                String adverse = text(section, "adverseNote");
                parts.add(adverse.isEmpty() ? "有不良反应" : "不良反应：" + adverse);
            }
            add(parts, SYMPTOM.get(text(section, "disposition")));
            add(parts, text(section, "retestNote"));
            if (FollowupType.PLAN_COMMUNICATION.name().equals(code)) {
                String feedback = text(section, "customerFeedback");
                add(parts, feedback.isEmpty() ? COMMUNICATION.get(text(section, "result")) : feedback);
                add(parts, text(section, "changePoints"));
            }
            add(parts, text(section, "content"));
            if (parts.isEmpty()) {
                add(parts, text(section, "adherenceNote"));
                add(parts, text(section, "symptomNote"));
            }
        }
        String guidance = text(content, "guidance");
        if (!guidance.isEmpty() && !parts.contains(guidance)) {
            parts.add(guidance);
        }
        if (parts.isEmpty()) {
            return StringUtils.hasText(fallback) ? clip(fallback, 240) : "已完成随访";
        }
        return clip(String.join("，", parts), 240);
    }

    public static String taskResult(WorkspaceTaskType type, boolean intakeReview, String teamName, String reply) {
        return switch (type) {
            case TEAM_ASSIGN -> StringUtils.hasText(teamName) ? "已分配到" + teamName : "已分配健管组";
            case PLAN_CREATE -> intakeReview ? "已确认评估并完成方案" : "已制定并发布管理方案";
            case PLAN_REVIEW -> "已完成方案复核";
            case REPORT_REVIEW -> "已审阅并发布报告";
            case MED_FEEDBACK -> StringUtils.hasText(reply) ? clip("已回复：" + reply, 240) : "已处理用药反馈";
            case MED_VERIFY -> "已核对患者自添加的用药";
            case ASSESSMENT_ESCALATION -> "评估升级已核对";
            case PROFILE_LINK -> "已确认关联就诊人";
            case METRIC_ALERT, EXERCISE_ALERT, FOLLOW_UP -> "已处理";
        };
    }

    public static String chatResult(int count, List<String> messages) {
        String body = String.join(" ", messages);
        String head = count > 1 ? "发送 " + count + " 条消息：" : "";
        return clip(head + body, 240);
    }

    public static JsonNode json(String raw) {
        try {
            JsonNode node = JsonUtils.readTree(raw);
            return node == null ? JsonUtils.emptyObject() : node;
        } catch (IllegalArgumentException e) {
            return JsonUtils.emptyObject();
        }
    }

    public static String text(JsonNode node, String key) {
        if (node == null) {
            return "";
        }
        JsonNode v = node.get(key);
        if (v == null || v.isNull() || v.isContainerNode()) {
            return "";
        }
        return v.asText("").trim();
    }

    public static boolean flag(JsonNode node, String key) {
        JsonNode v = node == null ? null : node.get(key);
        return v != null && !v.isNull() && (v.asBoolean(false) || "true".equalsIgnoreCase(v.asText("")));
    }

    public static String clip(String raw, int max) {
        if (raw == null) {
            return "";
        }
        String s = raw.replaceAll("\\s+", " ").trim();
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }

    private static void add(List<String> parts, String value) {
        if (StringUtils.hasText(value) && !parts.contains(value.trim())) {
            parts.add(value.trim());
        }
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }
}
