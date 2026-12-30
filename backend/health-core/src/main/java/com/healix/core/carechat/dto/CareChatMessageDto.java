package com.healix.core.carechat.dto;

import com.healix.core.media.MediaFileDto;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class CareChatMessageDto {
    private String id;
    private String threadId;
    private String senderType;
    private String senderStaffId;
    private String senderAccountId;
    private String senderName;
    private String contentType;
    private String content;
    /** 图片、文件消息关联的 media_file.id */
    private String mediaFileId;
    /** 附件信息与临时访问地址 */
    private MediaFileDto media;
    private String clientMsgId;
    private LocalDateTime gmtCreated;
    private boolean recalled;
    /** 是否已从这条消息提取数据写入档案，仅健管侧返回。 */
    private boolean extracted;
    private LocalDateTime extractedAt;
}
