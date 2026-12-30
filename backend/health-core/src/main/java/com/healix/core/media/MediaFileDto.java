package com.healix.core.media;

import lombok.Getter;
import lombok.Setter;

/** 对外的文件信息，不含桶名与对象键。 */
@Getter
@Setter
public class MediaFileDto {
    private String fileId;
    private String bizType;
    /** IMAGE / PDF / VIDEO */
    private String kind;
    private String name;
    private String mimeType;
    private long size;
    /** 临时访问地址；文件不可用时为 null */
    private String url;
    /** 地址剩余有效秒数 */
    private Long expiresIn;
    /** true 时需带登录凭证读取，地址按访问端区分 */
    private boolean authRequired;
}
