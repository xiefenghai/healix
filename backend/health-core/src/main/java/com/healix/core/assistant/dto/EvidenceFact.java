package com.healix.core.assistant.dto;

import java.time.LocalDateTime;

/** 洞察证据 / 事实表里的一条事实。数字来自后端计算，不由模型填写。 */
public record EvidenceFact(
        String factId,
        String label,
        String value,
        String unit,
        LocalDateTime observedAt,
        String sourceTable,
        String sourceId) {}
