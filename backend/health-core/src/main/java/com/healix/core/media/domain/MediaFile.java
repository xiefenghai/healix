package com.healix.core.media.domain;

import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 媒体文件元数据。文件本体在对象存储，这里不存二进制。 */
@Getter
@Setter
public class MediaFile {
    private String id;
    private String tenantId;
    private String orgId;
    private String peopleId;
    private String bizType;
    private String storageType;
    private String bucket;
    private String objectKey;
    private String originalName;
    private String mimeType;
    private Long fileSize;
    private String uploaderType;
    private String uploaderId;
    private LocalDateTime createdAt;
    private LocalDateTime deletedAt;
}
