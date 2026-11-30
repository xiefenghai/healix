package com.healix.core.assistant.enums;

/** AI 会话状态。同一就诊人 ACTIVE 超过上限时，最旧的自动 ARCHIVED。 */
public enum AiSessionStatusEnum {
    ACTIVE,
    ARCHIVED;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
