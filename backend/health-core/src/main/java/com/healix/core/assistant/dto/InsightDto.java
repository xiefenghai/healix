package com.healix.core.assistant.dto;

import java.time.LocalDateTime;
import java.util.List;

public record InsightDto(
        String id,
        String ruleCode,
        String priority,
        String status,
        String title,
        String displayText,
        List<EvidenceFact> evidence,
        LocalDateTime validUntil,
        boolean personalized) {}
