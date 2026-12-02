package com.healix.agent.harness;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.util.StringUtils;

/**
 * B 端模型自由文本的业务状态约束（设计 §7.5）。
 * 仅用于无结构化结果的 Planner 最终文本与业务问答自由文本；
 * Handler 模板 / 结构化结果不经过本规则。
 */
public final class StaffReplyStatusRule {

    public static final String RULE_ACTION_CLAIM = "ACTION_CLAIM";

    /**
     * 第一人称完成声明 + 业务动作词。
     * 故意不匹配「当前方案已发布于…」这类第三人称/状态描述。
     */
    private static final Pattern ACTION_CLAIM = Pattern.compile(
            "(?<claim>我已(?:经)?|已为[你您]|已帮[你您]|已经帮[你您]|已经替[你您]|我帮[你您])"
                    + "[^。！？\\n]{0,30}"
                    + "(?<action>建档|创建|生成|保存|提交|发布|生效|录入|入库|写入|修改|修订|更新|分组|分配|发送|通知|完成)");

    private StaffReplyStatusRule() {}

    public record Result(String text, boolean rewritten, String rule, List<String> hitTokens) {}

    public static Result apply(String freeText) {
        if (!StringUtils.hasText(freeText)) {
            return new Result(freeText == null ? "" : freeText, false, null, List.of());
        }
        Matcher m = ACTION_CLAIM.matcher(freeText);
        List<String> hits = new ArrayList<>();
        while (m.find()) {
            hits.add(m.group("claim") + "…" + m.group("action"));
        }
        if (hits.isEmpty()) {
            return new Result(freeText, false, null, List.of());
        }
        Map<String, Object> fields = new java.util.LinkedHashMap<>();
        AgentExecutionContext ctx = AgentExecutionContext.current();
        if (ctx != null) {
            fields.putAll(AgentExecutionLog.base(ctx));
        }
        fields.put("rule", RULE_ACTION_CLAIM);
        fields.put("hitTokens", String.join(",", hits));
        AgentExecutionLog.warn("STAFF_REPLY_REWRITTEN", fields);
        return new Result(AgentErrors.ACTION_CLAIM_REWRITE, true, RULE_ACTION_CLAIM, List.copyOf(hits));
    }
}
