package com.healix.agent.assistant.evidence;

/** 体征趋势方向；仅 DELTA 可从符号推导。CURRENT_VALUE 必须为 N_A。 */
public enum FactDirection {
    INCREASE,
    DECREASE,
    STABLE,
    UNKNOWN,
    N_A
}
