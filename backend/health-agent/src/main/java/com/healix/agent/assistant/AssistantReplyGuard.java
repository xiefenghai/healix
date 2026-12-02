package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.safety.SafetyValidator;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 输出校验：SafetyValidator + 禁词 + 数字接地。
 *
 * <p>AD-FACT-01 R10-Lite：主路径按 {@link AnswerRequirement} 仅允许本轮成功 contribution 中匹配字段的数字；
 * 未传 Requirement 时保留旧行为（sheet ∪ ALWAYS_OK），供 B3/P13 二次校验等入口使用。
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

    private static final String[] NEGATION_PREFIXES = {
        "不能", "不可以", "无法", "不会", "不要", "不做", "禁止", "勿", "别", "拒绝", "无法提供", "不能提供"
    };

    /**
     * 旧路径格式/窗口常量。主路径 Requirement 校验<strong>不得</strong>用本集合放行健康测量数字串用。
     * ALWAYS_OK 技术债保持开放，未宣称已关闭。
     */
    private static final Set<String> ALWAYS_OK = Set.of(
            "7", "14", "30", "90", "24", "60", "100", "0", "1", "2", "3", "4", "5", "6", "8", "9", "10", "12");

    private final SafetyValidator safetyValidator;

    /** 兼容入口：无 Requirement / contribution 时走 sheet ∪ ALWAYS_OK（B3/P13 等）。 */
    public Result validate(String tenantId, String peopleId, String draft, AssistantFactSheet sheet) {
        return validate(tenantId, peopleId, draft, sheet, null, null);
    }

    /**
     * 主路径：按 Requirement + 本轮成功 contributions 做字段级数字接地。
     *
     * @param requirement 为 null 时回退旧白名单逻辑
     * @param contributions 本轮成功贡献；Requirement 非 null 时用于构建允许数字
     */
    public Result validate(
            String tenantId,
            String peopleId,
            String draft,
            AssistantFactSheet sheet,
            AnswerRequirement requirement,
            List<ToolCallFactContribution> contributions) {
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
        if (requirement != null) {
            if (!groundingOkForRequirement(afterSafety, requirement, contributions)) {
                return new Result(Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL);
            }
        } else if (!groundingOkLegacy(afterSafety, sheet)) {
            return new Result(Outcome.GROUNDING_FAIL, "", AssistantConstants.SAFETY_GROUNDING_FAIL);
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

    /** 旧逻辑：sheet ∪ ALWAYS_OK。 */
    private boolean groundingOkLegacy(String text, AssistantFactSheet sheet) {
        Set<String> allowed = new HashSet<>(ALWAYS_OK);
        if (sheet != null) {
            allowed.addAll(sheet.groundingNumbers());
        }
        return numbersGrounded(text, allowed);
    }

    /**
     * R10-Lite：仅本轮成功 contribution 中、与 Requirement 匹配的 fact 的 value 数字可放行。
     * UNKNOWN → 不允许精确接地通过（文中出现业务数字则失败）。
     */
    boolean groundingOkForRequirement(
            String text, AnswerRequirement requirement, List<ToolCallFactContribution> contributions) {
        if (requirement == AnswerRequirement.UNKNOWN) {
            return !containsBusinessNumber(text);
        }
        if (!statusClaimsSupported(text, requirement, contributions)) {
            return false;
        }
        Set<String> allowed = numbersFromMatchingFacts(requirement, contributions);
        // 无匹配事实时：不允许任何业务数字通过（含 ALWAYS_OK 中的 5/60 等）
        // TREND 不把 7/14 无条件加入白名单；「近7天」类窗口数字由 numbersGrounded 局部跳过
        return numbersGrounded(text, allowed);
    }

    /**
     * STATUS：正向达标须 reached=true；否定达标须 reached=false；不得仅因存在 reached 就放行任意极性。
     */
    static boolean statusClaimsSupported(
            String text, AnswerRequirement requirement, List<ToolCallFactContribution> contributions) {
        if (requirement != AnswerRequirement.STATUS) {
            return true;
        }
        boolean reachedTrue = false;
        boolean reachedFalse = false;
        if (contributions != null) {
            for (ToolCallFactContribution c : contributions) {
                if (c == null || !c.success() || c.contributedFacts() == null) {
                    continue;
                }
                for (EvidenceFact f : c.contributedFacts()) {
                    if (f == null || !isAllowedFactId(requirement, f.factId())) {
                        continue;
                    }
                    String v = trim(f.value());
                    if ("true".equalsIgnoreCase(v)) {
                        reachedTrue = true;
                    } else if ("false".equalsIgnoreCase(v)) {
                        reachedFalse = true;
                    }
                }
            }
        }
        String t = text == null ? "" : text;
        boolean positive = containsStatusPositive(t);
        boolean negative = containsStatusNegative(t);
        if (positive && !negative) {
            return reachedTrue;
        }
        if (negative && !positive) {
            return reachedFalse;
        }
        if (positive && negative) {
            return false; // 方向冲突，保守拒绝
        }
        // 无明确达标极性：不放宽；仅允许无业务数字的非结论性文案
        return !containsBusinessNumber(t);
    }

    private static boolean containsStatusPositive(String t) {
        return t.contains("已达标")
                || t.contains("已经达标")
                || t.contains("达标了")
                || (t.contains("达标") && !containsStatusNegative(t));
    }

    private static boolean containsStatusNegative(String t) {
        return t.contains("未达标")
                || t.contains("没有达标")
                || t.contains("尚未达标")
                || t.contains("还没达标")
                || t.contains("不达标");
    }

    static Set<String> numbersFromMatchingFacts(
            AnswerRequirement requirement, List<ToolCallFactContribution> contributions) {
        Set<String> nums = new HashSet<>();
        if (contributions == null) {
            return nums;
        }
        for (ToolCallFactContribution c : contributions) {
            if (c == null || !c.success() || c.contributedFacts() == null) {
                continue;
            }
            for (EvidenceFact f : c.contributedFacts()) {
                if (f == null || !isAllowedFactId(requirement, f.factId())) {
                    continue;
                }
                addNumbersFromValue(nums, f.value());
                // 趋势 delta 常为负值；回答「下降了2kg」只出现绝对值
                if (requirement == AnswerRequirement.TREND) {
                    addAbsIfNumeric(nums, f.value());
                }
            }
        }
        return nums;
    }

    private static void addAbsIfNumeric(Set<String> nums, String value) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        try {
            double d = Double.parseDouble(value.trim());
            addNum(nums, strip(Double.toString(Math.abs(d))));
        } catch (NumberFormatException ignored) {
            // ignore
        }
    }

    /**
     * Requirement → 允许的 factId 规则（真实命名）。
     * CURRENT_VALUE 仅 {@code goal.*.current}（B2 当前体重），不允许任意 {@code trend.*.latest}。
     */
    static boolean isAllowedFactId(AnswerRequirement requirement, String factId) {
        if (!StringUtils.hasText(factId) || requirement == null || requirement == AnswerRequirement.UNKNOWN) {
            return false;
        }
        String id = factId.trim();
        return switch (requirement) {
            case GOAL_PROGRESS -> id.startsWith("goal.") && id.endsWith(".progressPct");
            case GOAL_REMAINING -> id.startsWith("goal.") && id.endsWith(".remaining");
            case STATUS -> id.startsWith("goal.") && id.endsWith(".reached");
            case TREND -> id.startsWith("trend.") && id.endsWith(".delta");
            case CURRENT_VALUE -> id.startsWith("goal.") && id.endsWith(".current");
            case UNKNOWN -> false;
        };
    }

    private static void addNumbersFromValue(Set<String> nums, String value) {
        if (!StringUtils.hasText(value)) {
            return;
        }
        String v = value.trim();
        if (v.contains("/") && v.matches("\\d{2,3}\\s*/\\s*\\d{2,3}")) {
            for (String p : v.split("/")) {
                addNum(nums, p.trim());
            }
            return;
        }
        if (v.matches("-?\\d+(?:\\.\\d+)?")) {
            addNum(nums, v);
            return;
        }
        Matcher m = NUMBER.matcher(v);
        while (m.find()) {
            addNum(nums, m.group(1).replace(",", ""));
        }
    }

    private static void addNum(Set<String> nums, String raw) {
        String t = raw.trim();
        if (t.isEmpty()) {
            return;
        }
        nums.add(t);
        if (t.contains(".")) {
            String s = t.replaceAll("0+$", "").replaceAll("\\.$", "");
            if (!s.isEmpty()) {
                nums.add(s);
            }
        }
    }

    private boolean numbersGrounded(String text, Set<String> allowed) {
        Matcher bp = BP_PAIR.matcher(text);
        while (bp.find()) {
            String a = bp.group(1);
            String b = bp.group(2);
            boolean ok = allowed.contains(a + "/" + b)
                    || (allowed.contains(a) && allowed.contains(b))
                    || (allowed.contains(strip(a)) && allowed.contains(strip(b)));
            if (!ok) {
                return false;
            }
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            if (isYearLike(raw) || isDateFragment(text, m.start()) || isDurationDaysFragment(text, m.end())) {
                continue;
            }
            if (!matchesAllowed(raw, allowed)) {
                return false;
            }
        }
        return true;
    }

    /** 是否含需接地的业务数字（跳过年月日与「N天」窗口片段）。 */
    static boolean containsBusinessNumber(String text) {
        if (!StringUtils.hasText(text)) {
            return false;
        }
        Matcher m = NUMBER.matcher(text);
        while (m.find()) {
            String raw = m.group(1).replace(",", "");
            if (isYearLike(raw) || isDateFragment(text, m.start()) || isDurationDaysFragment(text, m.end())) {
                continue;
            }
            return true;
        }
        Matcher bp = BP_PAIR.matcher(text);
        return bp.find();
    }

    /**
     * 「近7天」「14天内」等：数字紧跟「天」视为时间窗口表述，不作为测量值接地。
     * 不把 7/14 加入业务白名单；「下降了14公斤」中 14 后非「天」，仍须绑定 delta。
     */
    static boolean isDurationDaysFragment(String text, int numberEndExclusive) {
        if (text == null || numberEndExclusive < 0 || numberEndExclusive >= text.length()) {
            return false;
        }
        return text.charAt(numberEndExclusive) == '天';
    }

    private static boolean matchesAllowed(String raw, Set<String> allowed) {
        if (allowed.contains(raw) || allowed.contains(strip(raw))) {
            return true;
        }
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

    private static String trim(String v) {
        return v == null ? "" : v.trim();
    }

    private static boolean isYearLike(String raw) {
        return raw.length() == 4 && raw.startsWith("20");
    }

    private static boolean isDateFragment(String text, int start) {
        int from = Math.max(0, start - 2);
        int to = Math.min(text.length(), start + 6);
        String win = text.substring(from, to).toLowerCase(Locale.ROOT);
        return win.contains("月") || win.contains("日") || win.contains("-") || win.contains("/");
    }
}
