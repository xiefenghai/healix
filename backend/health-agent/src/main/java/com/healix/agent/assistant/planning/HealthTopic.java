package com.healix.agent.assistant.planning;

/** 用户问题中识别到的健康主题（不得凭空发明）。 */
public enum HealthTopic {
    WEIGHT,
    BLOOD_PRESSURE,
    BLOOD_GLUCOSE,
    BMI,
    PLAN,
    GOAL,
    SERVICE,
    CAPABILITIES,
    /** 饮食等现网无 Patient Tool 的主题。 */
    DIET,
    ASSESSMENT,
    REPORT,
    /** 模糊「身体/状态」等，通常导向 UNKNOWN。 */
    BODY_STATUS
}
