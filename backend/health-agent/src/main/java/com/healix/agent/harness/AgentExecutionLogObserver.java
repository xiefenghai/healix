package com.healix.agent.harness;

import java.util.Map;

/**
 * Harness 结构化日志旁路观察者。由观测 Sidecar 注册；回调异常必须由调用方吞掉。
 *
 * <p>不得改变日志字段、级别或写入时机；不得反向影响业务执行。
 */
@FunctionalInterface
public interface AgentExecutionLogObserver {

    /**
     * @param level INFO / WARN / ERROR
     * @param event 既有事件名（如 EXECUTION_COMPLETED、MODEL_RESPONSE）
     * @param fields 与业务日志相同的字段视图；调用方不得假设可变或长期持有
     */
    void onEvent(String level, String event, Map<String, ?> fields);
}
