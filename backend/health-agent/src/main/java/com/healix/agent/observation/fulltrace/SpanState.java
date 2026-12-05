package com.healix.agent.observation.fulltrace;

/** 观测 Span 生命周期状态（进程内；非业务终态、非 DB Header status）。 */
public enum SpanState {
    OPEN,
    CLOSED,
    FAILED
}
