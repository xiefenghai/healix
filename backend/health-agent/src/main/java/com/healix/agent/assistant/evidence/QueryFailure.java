package com.healix.agent.assistant.evidence;

/** 工具/查询失败摘要。P0 Builder 可接收外部传入列表；默认空。 */
public record QueryFailure(String toolCode, String a6Kind, String messageSanitized, boolean blocking) {

    public QueryFailure {
        toolCode = toolCode == null ? "" : toolCode;
        a6Kind = a6Kind == null ? "" : a6Kind;
        messageSanitized = messageSanitized == null ? "" : messageSanitized;
    }
}
