package com.healix.core.carechat.dto;

import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CareChatSendRequest {
    /** 文字消息必填；发送附件时忽略 */
    @Size(max = 2000)
    private String content;

    /** 已上传文件的 media_file.id */
    @Size(max = 32)
    private String mediaFileId;

    @Size(max = 64)
    private String clientMsgId;
}
