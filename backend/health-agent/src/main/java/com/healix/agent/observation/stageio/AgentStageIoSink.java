package com.healix.agent.observation.stageio;

/**
 * Stage I/O 旁路接收器。由 health-app 观测装配注册；实现必须吞掉全部异常。
 */
@FunctionalInterface
public interface AgentStageIoSink {

    void accept(AgentStageIoRecord record);
}
