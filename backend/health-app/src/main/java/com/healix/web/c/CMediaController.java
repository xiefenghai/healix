package com.healix.web.c;

import com.healix.common.result.ApiResult;
import com.healix.core.media.MediaAccessService;
import com.healix.core.media.MediaFileDto;
import com.healix.security.SecurityUtils;
import com.healix.web.support.MediaWebSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** C 端私有文件上传与临时链接，仅限账号已绑定的就诊人。 */
@RestController
@RequestMapping("/api/c/v1/media")
@RequiredArgsConstructor
public class CMediaController {

    private final MediaAccessService mediaAccessService;

    @PostMapping("/upload")
    public ApiResult<MediaFileDto> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String threadId,
            @RequestParam(required = false) String orgId,
            @RequestParam(required = false) String bizType) {
        return ApiResult.ok(mediaAccessService.uploadForPatient(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireAccountId(),
                SecurityUtils.requireContext().getPatientId(),
                threadId,
                orgId,
                MediaWebSupport.part(bizType, file)));
    }

    @GetMapping("/{fileId}/url")
    public ApiResult<MediaFileDto> url(@PathVariable String fileId) {
        return ApiResult.ok(mediaAccessService.urlForPatient(
                SecurityUtils.requireTenantId(), SecurityUtils.requireAccountId(), fileId));
    }

    @GetMapping("/{fileId}/content")
    public ResponseEntity<Resource> content(@PathVariable String fileId) {
        return MediaWebSupport.content(mediaAccessService.contentForPatient(
                SecurityUtils.requireTenantId(), SecurityUtils.requireAccountId(), fileId));
    }
}
