package com.healix.core.assistant.dto;

import java.time.LocalDateTime;

/** 会话列表项；peopleId 回显 JWT 就诊人，前端用来断言没有串人。 */
public record SessionDto(
        String sessionId,
        String peopleId,
        String status,
        String title,
        LocalDateTime lastMessageAt,
        String preview) {}
