package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import lombok.Getter;
import lombok.Setter;

/** 一轮助手调用的审计。draftReply 仅内部使用，任何 C/B 接口都不得返回。 */
@Getter
@Setter
public class AiTurnAudit extends BaseEntity {
    private String accountId;
    private String peopleId;
    private String tenantId;
    private String sessionId;
    private String userMessageId;
    private String assistantMessageId;
    private String intent;
    private String promptVersion;
    private Integer contextVersion;
    private String contextJson;
    private String promptSha256;
    private String draftReply;
    private String finalReply;
    private String safetyAction;
    private String modelName;
    private Integer latencyMs;
    private Integer tokenIn;
    private Integer tokenOut;
}
