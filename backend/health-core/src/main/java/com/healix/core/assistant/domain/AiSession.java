package com.healix.core.assistant.domain;

import com.healix.common.domain.BaseEntity;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** C 端 AI 会话：固定绑定一个就诊人与创建账号，不随切换就诊人改绑。 */
@Getter
@Setter
public class AiSession extends BaseEntity {
    private String accountId;
    private String peopleId;
    private String tenantId;
    private String title;
    private String status;
    private LocalDateTime lastMessageAt;
    private Integer contextVersion;
}
