package com.healix.agent.assistant.planning;

/** 健康问题意图形态（业务理解，非 AD-FACT-01 接地枚举）。 */
public enum HealthIntentKind {
    /** 单一主题或单一语义面。 */
    SINGLE,
    /** 多个主题或同一主题多个语义面。 */
    COMPOSITE,
    /** 无法可靠识别。 */
    UNKNOWN
}
