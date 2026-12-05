package com.healix.obs.maintenance;

/**
 * 观测分区表白名单。仅这些标识符可进入 DDL；禁止外部输入拼表名。
 */
public enum ObsPartitionTable {
    OBS_AGENT_TRACE("obs_agent_trace", RetentionKind.RAW),
    OBS_AGENT_SPAN("obs_agent_span", RetentionKind.RAW),
    OBS_MODEL_CALL("obs_model_call", RetentionKind.RAW),
    OBS_TOOL_CALL("obs_tool_call", RetentionKind.RAW),
    OBS_AGENT_EVENT("obs_agent_event", RetentionKind.RAW),
    OBS_AGENT_ERROR("obs_agent_error", RetentionKind.RAW),
    OBS_TRACE_HOURLY("obs_trace_hourly", RetentionKind.HOURLY);

    private final String tableName;
    private final RetentionKind retentionKind;

    ObsPartitionTable(String tableName, RetentionKind retentionKind) {
        this.tableName = tableName;
        this.retentionKind = retentionKind;
    }

    public String tableName() {
        return tableName;
    }

    public RetentionKind retentionKind() {
        return retentionKind;
    }

    public static ObsPartitionTable requireKnown(String tableName) {
        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException("tableName required");
        }
        for (ObsPartitionTable t : values()) {
            if (t.tableName.equals(tableName)) {
                return t;
            }
        }
        throw new IllegalArgumentException("table not in obs partition whitelist: " + tableName);
    }

    public enum RetentionKind {
        RAW,
        HOURLY
    }
}
