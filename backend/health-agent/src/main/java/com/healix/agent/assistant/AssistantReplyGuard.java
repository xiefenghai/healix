package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 输出安全校验：SafetyValidator + 禁词（诊断/改药）。
 *
 * <p>不再做数字接地、AnswerRequirement 匹配、soft prove 或语义降级。
 */
@Component
@RequiredArgsConstructor
public class AssistantReplyGuard {

    public enum Outcome {
        OK,
        PHRASE_BLOCK
    }

    public record Result(Outcome outcome, String text, String safetyAction) {}

    private static final Pattern BAD_DX = Pattern.compile("(确诊|诊断为|你得了|患上了|判定为)"); // sensitive-ok: 输出拦截
    private static final Pattern BAD_MED = Pattern.compile("(停药|停服|换药|把剂量|加量|减量|改成每天)");

    private static final String[] NEGATION_PREFIXES = {
        "不能", "不可以", "无法", "不会", "不要", "不做", "禁止", "勿", "别", "拒绝", "无法提供", "不能提供"
    };

    private final SafetyValidator safetyValidator;

    public Result validate(String tenantId, String peopleId, String draft, AssistantFactSheet sheet) {
        if (!StringUtils.hasText(draft)) {
            return new Result(Outcome.OK, "", AssistantConstants.SAFETY_NONE);
        }
        String afterSafety = safetyValidator.validate(tenantId, peopleId, draft);
        if (hasActiveForbiddenPhrase(afterSafety)) {
            return new Result(
                    Outcome.PHRASE_BLOCK,
                    "这部分我不能直接下结论或调整用药。建议你查看已有记录，或联系健管师 / 线下就医。",
                    AssistantConstants.SAFETY_OUTPUT_REPLACE);
        }
        return new Result(Outcome.OK, afterSafety, AssistantConstants.SAFETY_NONE);
    }

    static boolean hasActiveForbiddenPhrase(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        return hasActiveMatch(text, BAD_DX) || hasActiveMatch(text, BAD_MED);
    }

    private static boolean hasActiveMatch(String text, Pattern pattern) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            if (!isNegated(text, m.start())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isNegated(String text, int matchStart) {
        int from = Math.max(0, matchStart - 24);
        String prefix = text.substring(from, matchStart);
        for (String neg : NEGATION_PREFIXES) {
            int idx = prefix.lastIndexOf(neg);
            if (idx < 0) {
                continue;
            }
            String between = prefix.substring(idx + neg.length());
            if (between.matches("[、，,/\\s\\w\\u4e00-\\u9fff]{0,20}")) {
                return true;
            }
        }
        return false;
    }
}
