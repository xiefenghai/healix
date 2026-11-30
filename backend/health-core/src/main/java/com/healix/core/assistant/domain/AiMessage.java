package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/** AI 会话内一条消息（USER / ASSISTANT / SYSTEM）。 */
@Getter
@Setter
public class AiMessage extends BaseEntity {
    private String sessionId;
    private String peopleId;
    private String role;
    private String status;
    private String content;
    private String clientMsgId;
    private String intent;
    private String replyToMessageId;
    private Integer modelUsed;
    private Integer tokenIn;
    private Integer tokenOut;
    private String errorCode;
}
