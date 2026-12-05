package com.healix.obs.core;

import java.time.LocalDateTime;

/** 映射表已存在行（含 FOR UPDATE 锁住后的快照）。 */
public record ObsLookupSnapshot(
        String traceId,
        LocalDateTime startTime,
        String tenantId,
        String agentType,
        String status
) {
}
