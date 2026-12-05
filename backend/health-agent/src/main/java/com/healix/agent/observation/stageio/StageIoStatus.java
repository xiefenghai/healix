package com.healix.agent.observation.stageio;

/** 节点执行/采集状态。 */
public enum StageIoStatus {
    OK,
    FAIL,
    ERROR,
    SKIPPED,
    BLOCKED,
    DEGRADED,
    NOT_CAPTURED,
    CAPTURE_FAILED
}
