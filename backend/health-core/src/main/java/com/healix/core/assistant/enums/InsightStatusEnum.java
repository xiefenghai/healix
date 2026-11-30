package com.healix.core.assistant.enums;

/** 洞察生命周期：NEW 刚写入 → ACTIVE 已曝光 → READ 已读；DISMISSED 用户关闭；EXPIRED 过期或被取代。 */
public enum InsightStatusEnum {
    NEW,
    ACTIVE,
    READ,
    DISMISSED,
    EXPIRED;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
