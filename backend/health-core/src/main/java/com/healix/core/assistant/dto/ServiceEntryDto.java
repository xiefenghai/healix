package com.healix.core.assistant.dto;

import lombok.Getter;
import lombok.Setter;

/**
 * 专属服务入口（只读聚合，不创建聊天消息）。
 * handoff：CARE_CHAT 去人工沟通（先调 care-chat/contact）；JOIN 去入组；NONE 无可用入口。
 */
@Getter
@Setter
public class ServiceEntryDto {
    private boolean inCare;
    /** CARE / FREE */
    private String mode;
    private String orgId;
    private String orgName;
    private String staffId;
    private String staffName;
    private String staffTitle;
    private int unreadCount;
    /** CARE_CHAT / JOIN / NONE */
    private String handoff;
    private String ctaLabel;
}
