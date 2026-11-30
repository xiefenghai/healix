package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import java.time.LocalDate;
import lombok.Getter;
import lombok.Setter;

/** 今日健康小建议：洞察的一天投影，同一指纹当天唯一。 */
@Getter
@Setter
public class AiDailyAdvice extends BaseEntity {
    private String peopleId;
    private String tenantId;
    private LocalDate bizDate;
    private String adviceFingerprint;
    private String origin;
    private String category;
    private String priority;
    private String insightId;
    private String title;
    private String body;
    private Integer personalized;
    private String sourceLabel;
    private String status;
    private Integer sortNo;
}
