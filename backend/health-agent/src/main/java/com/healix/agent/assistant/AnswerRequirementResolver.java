package com.healix.agent.assistant;

import java.util.Locale;
import org.springframework.util.StringUtils;

/**
 * AD-FACT-01 R10-Lite：确定性 Requirement 识别。禁止 LLM；无法唯一确定 → {@link AnswerRequirement#UNKNOWN}。
 */
public final class AnswerRequirementResolver {

    private AnswerRequirementResolver() {}

    public static AnswerRequirement resolve(String userMessage) {
        if (!StringUtils.hasText(userMessage)) {
            return AnswerRequirement.UNKNOWN;
        }
        String msg = userMessage.trim();

        // 复合歧义：多类线索并存且无法拆成单一需求 → UNKNOWN
        int hits = 0;
        if (looksCurrentValue(msg)) {
            hits++;
        }
        if (looksTrend(msg)) {
            hits++;
        }
        if (looksGoalProgress(msg)) {
            hits++;
        }
        if (looksGoalRemaining(msg)) {
            hits++;
        }
        if (looksStatus(msg)) {
            hits++;
        }
        if (hits > 1) {
            return AnswerRequirement.UNKNOWN;
        }

        if (looksGoalRemaining(msg)) {
            return AnswerRequirement.GOAL_REMAINING;
        }
        if (looksGoalProgress(msg)) {
            return AnswerRequirement.GOAL_PROGRESS;
        }
        if (looksStatus(msg)) {
            return AnswerRequirement.STATUS;
        }
        if (looksTrend(msg)) {
            return AnswerRequirement.TREND;
        }
        if (looksCurrentValue(msg)) {
            return AnswerRequirement.CURRENT_VALUE;
        }
        return AnswerRequirement.UNKNOWN;
    }

    /** 还差多少 / 差几公斤 — 先于「完成多少」以免误伤。 */
    static boolean looksGoalRemaining(String msg) {
        return containsAny(msg, "还差多少", "还差几", "差多少公斤", "差几公斤", "还差几公斤");
    }

    static boolean looksGoalProgress(String msg) {
        if (looksGoalRemaining(msg)) {
            return false;
        }
        return containsAny(msg, "完成多少", "完成了多少", "完成比例", "进度多少", "进度是多少", "完成百分之")
                || (containsAny(msg, "减重目标", "目标进度", "减重进度")
                        && containsAny(msg, "完成", "进度", "%", "百分之"));
    }

    static boolean looksStatus(String msg) {
        return containsAny(msg, "是否达标", "达标了吗", "有没有达标", "已经达标了吗", "达标了没", "是否已经达标");
    }

    static boolean looksTrend(String msg) {
        return containsAny(msg, "有什么变化", "有哪些变化", "变化怎么样", "变化如何", "上升了吗", "下降了吗")
                || (containsAny(msg, "最近", "近7天", "近七天", "这一周")
                        && containsAny(msg, "变化", "趋势", "上升", "下降"));
    }

    static boolean looksCurrentValue(String msg) {
        // 现在/当前 + 多少；或「体重是多少」类
        if (containsAny(msg, "现在体重多少", "当前体重多少", "我现在体重多少", "现在体重是多少", "当前体重是多少")) {
            return true;
        }
        boolean timeNow = containsAny(msg, "现在", "当前");
        boolean askAmount = containsAny(msg, "多少", "是多少");
        boolean weight = containsAny(msg, "体重");
        return timeNow && askAmount && weight;
    }

    private static boolean containsAny(String msg, String... parts) {
        String m = msg.toLowerCase(Locale.ROOT);
        for (String p : parts) {
            if (p != null && !p.isEmpty() && m.contains(p.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }
}
