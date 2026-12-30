package com.healix.web.b.media;

import com.healix.common.result.ApiResult;
import com.healix.core.identity.enums.StaffRoleEnum;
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

/** B 端私有文件上传与临时链接。机构取当前工作机构。 */
@RestController
@RequestMapping("/api/b/v1/media")
@RequiredArgsConstructor
public class BMediaController {

    private final MediaAccessService mediaAccessService;

    @PostMapping("/upload")
    public ApiResult<MediaFileDto> upload(
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String peopleId,
            @RequestParam(required = false) String bizType) {
        return ApiResult.ok(mediaAccessService.uploadForStaff(staff(), peopleId, MediaWebSupport.part(bizType, file)));
    }

    @GetMapping("/{fileId}/url")
    public ApiResult<MediaFileDto> url(@PathVariable String fileId) {
        return ApiResult.ok(mediaAccessService.urlForStaff(staff(), fileId));
    }

    /** 本地存储的读取入口。 */
    @GetMapping("/{fileId}/content")
    public ResponseEntity<Resource> content(@PathVariable String fileId) {
        return MediaWebSupport.content(mediaAccessService.contentForStaff(staff(), fileId));
    }

    private static MediaAccessService.Staff staff() {
        return new MediaAccessService.Staff(
                SecurityUtils.requireTenantId(),
                SecurityUtils.requireCurrentOrgId(),
                SecurityUtils.requireStaffId(),
                SecurityUtils.requireContext().getRoles().contains(StaffRoleEnum.TENANT_ADMIN.name()));
    }
}
