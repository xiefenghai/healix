package com.healix.core.assistant.enums;

/**
 * 助手意图。写入 c_ai_message.intent；前五个同时是首页快捷提问 topic。
 * 动作按钮由意图推导（见 AssistantActionCatalog），不单独落库。
 */
public enum AssistantIntentEnum {
    STATUS,
    GOAL,
    EXERCISE,
    DIET,
    SLEEP,
    /** 今日方案 / 打卡 */
    PLAN,
    /** 用药进度类提问（不做调药建议） */
    MEDICATION,
    /** 找健管师 / 转人工 */
    SERVICE,
    /** 能力说明：能看哪些记录 / 能做什么（确定性模板，不走误拦） */
    CAPABILITY,
    CHITCHAT,
    /** 输入拦截（停药换药 / 索取诊断） */
    BLOCKED;

    public static AssistantIntentEnum ofOrNull(String value) {
        if (value == null) {
            return null;
        }
        for (AssistantIntentEnum e : values()) {
            if (e.name().equalsIgnoreCase(value.trim())) {
                return e;
            }
        }
        return null;
    }
}
