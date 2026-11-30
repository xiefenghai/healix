package com.healix.core.assistant.dto;

public record AdviceDto(
        String id,
        String category,
        String priority,
        String origin,
        boolean personalized,
        String title,
        String body,
        String sourceLabel,
        String insightId,
        String status) {}
