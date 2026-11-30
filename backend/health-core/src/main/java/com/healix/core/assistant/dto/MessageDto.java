package com.healix.core.assistant.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * C 端可见的 AI 消息。不含 draft_reply、prompt 等审计字段。
 * FAILED 的助手消息 content 恒为空串，前端只展示失败态与重试。
 */
public record MessageDto(
        String id,
        String role,
        String status,
        String content,
        String intent,
        String errorCode,
        LocalDateTime gmtCreated,
        List<ActionDto> actions) {}
