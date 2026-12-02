package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 输出校验：现有 SafetyValidator 链 + 诊断/调药句式 + 数字接地。
 * 接地失败 → 整轮 FAILED（v0.1.1），不伪造成功气泡。
 * 否定语境（不能/禁止/无法…）下的禁词不触发 PHRASE_BLOCK，避免模型拒答话术被二次误拦。
 */
@Component
@RequiredArgsConstructor
public class AssistantReplyGuard {

    public enum Outcome {
        OK,
        GROUNDING_FAIL,
        PHRASE_BLOCK
    }

    public record Result(Outcome outcome, String text, String safetyAction) {}

    private static final Pattern NUMBER = Pattern.compile(
            "(?<!\\d)(\\d{1,3}(?:,\\d{3})*(?:\\.\\d+)?|\\d+\\.\\d+|\\d+)(?!\\d)");

    private static final Pattern BP_PAIR = Pattern.compile("(\\d{2,3})\\s*/\\s*(\\d{2,3})");

    private static final Pattern BAD_DX = Pattern.compile("(确诊|诊断为|你得了|患上了|判定为)"); // sensitive-ok: 输出拦截
    private static final Pattern BAD_MED = Pattern.compile("(停药|停服|换药|把剂量|加量|减量|改成每天)");

    /** 匹配禁词前若出现这些否定前缀，视为安全拒答说明，不整段替换。 */
    private static final String[] NEGATION_PREFIXES = {
        "不能", "不可以", "无法", "不会", "不要", "不做", "禁止", "勿", "别", "拒绝", "无法提供", "不能提供"
    };

    /** 允许出现、不必落在事实表里的数字（天数窗、完成比等由调用方再补白名单）。 */
    private static final Set<String> ALWAYS_OK = Set.of(
            "7", "14", "30", "90", "24", "60", "100", "0", "1", "2", "3", "4", "5", "6", "8", "9", "10", "12");

    private final SafetyValidator safetyValidator;

    public Result validate(String tenantId, String peopleId, String draft, AssistantFactSheet sheet) {
        if (!StringUtils.hasText(draft)) {
            return new Result(Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL);
        }
        String afterSafety = safetyValidator.validate(tenantId, peopleId, draft);
        if (hasActiveForbiddenPhrase(afterSafety)) {
            return new Result(
                    Outcome.PHRASE_BLOCK,
                    "这部分我不能直接下结论或调整用药。建议你查看已有记录，或联系健管师 / 线下就医。",
                    AssistantConstants.SAFETY_OUTPUT_REPLACE);
        }
        if (!groundingOk(afterSafety, sheet)) {
            return new Result(Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL);
        }
        return new Result(Outcome.OK, afterSafety, AssistantConstants.SAFETY_NONE);
    }

    /** 禁词命中且前缀非否定时，才判定为违规处方/诊断句。 */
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
        // 覆盖「禁止停药/换药」「不做停药、换药」这类列举：否定词可能在更早的列表项前
        int from = Math.max(0, matchStart - 24);
        String prefix = text.substring(from, matchStart);
        for (String neg : NEGATION_PREFIXES) {
            int idx = prefix.lastIndexOf(neg);
            if (idx < 0) {
                continue;
            }
            String between = prefix.substring(idx + neg.length());
            // 否定词到禁词之间只允许顿号/斜杠/顿号分隔的短列举
            if (between.matches("[、，,/\\s\\w\\u4e00-\\u9fff]{0,20}")) {
                return true;
            }
        }
        return false;
    }

    private boolean groundingOk(String text, AssistantFactSheet sheet) {
        Set<String> allowed = new HashSet<>(ALWAYS_OK);
        if (sheet != null) {
            allowed.addAll(sheet.groundingNumbers());
        }
        // 成对血压先整体核对
        Matcher bp = BP_PAIR.matcher(text);
        while (bp.find()) {
            String pair = bp.group(1) + "/" + bp.group(2);
            String a = bp.group(1);
            String b = bp.group(2);
            boolean ok = allowed.contains(pair)
                    || (allowed.contains(a) && allowed.contains(b))
                    || (allowed.contains(strip(a)) && allowed.contains(strip(b)));
            if (!ok) {
                return false;
            }
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            if (isYearLike(raw) || isDateFragment(text, m.start())) {
                continue;
            }
            if (!matchesAllowed(raw, allowed)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesAllowed(String raw, Set<String> allowed) {
        if (allowed.contains(raw) || allowed.contains(strip(raw))) {
            return true;
        }
        // 71.10 vs 71.1
        try {
            double d = Double.parseDouble(raw);
            for (String a : allowed) {
                try {
                    if (Math.abs(Double.parseDouble(a) - d) < 1e-6) {
                        return true;
                    }
                } catch (NumberFormatException ignored) {
                    // skip
                }
            }
        } catch (NumberFormatException ignored) {
            return false;
        }
        return false;
    }

    private static String strip(String t) {
        if (!t.contains(".")) {
            return t;
        }
        return t.replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static boolean isYearLike(String raw) {
        return raw.length() == 4 && raw.startsWith("20");
    }

    /** 粗略跳过「2026-11-29」「11月29日」里的日历数字 */
    private static boolean isDateFragment(String text, int start) {
        int from = Math.max(0, start - 2);
        int to = Math.min(text.length(), start + 6);
        String win = text.substring(from, to).toLowerCase(Locale.ROOT);
        return win.contains("月") || win.contains("日") || win.contains("-") || win.contains("/");
    }
}
