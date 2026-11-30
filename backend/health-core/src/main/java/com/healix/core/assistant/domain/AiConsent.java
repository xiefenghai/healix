package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 账号对「用该就诊人的指标与方案作答」的同意态。 */
@Getter
@Setter
public class AiConsent extends BaseEntity {
    private String accountId;
    private String peopleId;
    private String policyVersion;
    private LocalDateTime consentedAt;
}
