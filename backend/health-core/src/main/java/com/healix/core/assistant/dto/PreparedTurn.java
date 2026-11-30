package com.healix.core.assistant.dto;

import com.healix.core.assistant.domain.AiMessage;
import com.healix.core.assistant.domain.AiSession;

/**
 * 一次发送的落库准备结果。replay=true 表示同一 clientMsgId 已有最终态助手消息，直接返回，不再调模型。
 */
public record PreparedTurn(AiSession session, AiMessage userMessage, AiMessage assistantMessage, boolean replay) {}
