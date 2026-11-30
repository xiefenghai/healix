package com.healix.core.assistant.dto;

import java.time.LocalDateTime;

/** consented=false 时前端弹一次「将用你的指标与方案作答」；同意后才允许发消息。 */
public record ConsentStatusDto(
        boolean consented, String policyVersion, String currentPolicyVersion, LocalDateTime consentedAt) {}
