package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 主动洞察：证据与文案分开，证据不由模型填写。 */
@Getter
@Setter
public class AiInsight extends BaseEntity {
    private String peopleId;
    private String tenantId;
    private String ruleCode;
    private String fingerprint;
    private String priority;
    private String status;
    private String title;
    private String templateText;
    private String displayText;
    private String narrativeStatus;
    private String evidenceJson;
    private LocalDateTime validUntil;
    private LocalDateTime readAt;
    private LocalDateTime dismissedAt;
    private LocalDateTime exposedAt;
}
