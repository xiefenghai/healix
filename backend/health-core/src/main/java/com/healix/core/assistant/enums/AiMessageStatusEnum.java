package com.healix.core.assistant.enums;

/** AI 消息状态。FAILED 的助手消息不展示正文，可用同一 clientMsgId 重试。 */
public enum AiMessageStatusEnum {
    PENDING,
    STREAMING,
    COMPLETED,
    FAILED,
    /** 输入拦截的固定拒绝回复（刻意的安全回复，不是失败） */
    BLOCKED;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
