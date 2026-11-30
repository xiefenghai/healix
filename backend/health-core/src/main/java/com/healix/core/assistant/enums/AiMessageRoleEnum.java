package com.healix.core.assistant.enums;

/** AI 消息角色。不复用人工沟通的 STAFF/PATIENT。 */
public enum AiMessageRoleEnum {
    USER,
    ASSISTANT,
    SYSTEM;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
