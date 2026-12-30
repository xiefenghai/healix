package com.healix.web.support;

import com.healix.core.media.MediaAccessService.FilePart;
import com.healix.core.media.MediaFileService;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;

public final class MediaWebSupport {

    private MediaWebSupport() {}

    public static FilePart part(String bizType, MultipartFile file) {
        return new FilePart(bizType, file.getOriginalFilename(), file.getContentType(), file.getSize(), file::getInputStream);
    }

    /** 返回 Resource 以支持视频的分段读取。 */
    public static ResponseEntity<Resource> content(MediaFileService.Content c) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(c.mimeType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, MediaFileService.disposition(c.name()))
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(new ByteArrayResource(c.body()));
    }
}
