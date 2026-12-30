package com.healix.core.media;

import com.healix.core.media.domain.MediaFile;
import java.io.InputStream;
import java.time.Duration;

/** 私有文件存储。调用前由业务层完成权限校验。 */
public interface MediaStorageService {

    String LOCAL = "local";
    String COS = "cos";

    /** @param authRequired true 表示读取该地址时需带登录凭证 */
    record AccessUrl(String url, boolean authRequired) {}

    String type();

    /** 当前环境的对象键前缀。 */
    String keyPrefix();

    /** 本地存储为 null。 */
    String bucket();

    void put(String objectKey, InputStream body, long size, String mimeType, String contentDisposition);

    byte[] read(MediaFile file);

    /** @param portal b 或 c，本地存储据此生成对应端的读取接口 */
    AccessUrl accessUrl(MediaFile file, Duration ttl, String portal);

    void delete(String objectKey);
}
