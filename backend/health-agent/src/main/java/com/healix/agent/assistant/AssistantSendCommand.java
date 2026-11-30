package com.healix.agent.assistant;

/**
 * 发消息命令：在请求线程拷贝身份，避免 SSE 异步线程丢失 RequestContext。
 */
public record AssistantSendCommand(
        String accountId,
        String peopleId,
        String tenantId,
        String sessionId,
        String content,
        String clientMsgId,
        String topic) {}
