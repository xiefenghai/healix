package com.healix.core.media;

import com.healix.common.exception.BusinessException;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.carechat.service.CareChatFacade;
import com.healix.core.media.domain.MediaFile;
import com.healix.core.patientcard.mapper.AccountPatientMapper;
import com.healix.core.identity.mapper.StaffOrgBindingMapper;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/** 上传与签发链接前，校验登录人对文件所属机构和患者的权限。 */
@Service
@RequiredArgsConstructor
public class MediaAccessService {

    private final MediaFileService mediaFileService;
    private final ArchiveAccessService archiveAccessService;
    private final StaffOrgBindingMapper staffOrgBindingMapper;
    private final AccountPatientMapper accountPatientMapper;
    private final CareChatFacade careChatFacade;

    public record FilePart(String bizType, String fileName, String declaredMime, long size, MediaFileService.Source source) {}

    public record Staff(String tenantId, String orgId, String staffId, boolean tenantAdmin) {}

    public MediaFileDto uploadForStaff(Staff staff, String peopleId, FilePart part) {
        String pid = StringUtils.hasText(peopleId) ? peopleId.trim() : null;
        assertStaff(staff, pid);
        return mediaFileService.issue(
                store(staff.tenantId(), staff.orgId(), pid, MediaFileService.STAFF, staff.staffId(), part),
                MediaFileService.PORTAL_B);
    }

    public MediaFileDto urlForStaff(Staff staff, String fileId) {
        return mediaFileService.issue(forStaff(staff, fileId), MediaFileService.PORTAL_B);
    }

    public MediaFileService.Content contentForStaff(Staff staff, String fileId) {
        return mediaFileService.read(forStaff(staff, fileId));
    }

    /** C 端上传：指定会话时跟随会话的机构与就诊人，否则按当前就诊人解析机构。 */
    public MediaFileDto uploadForPatient(
            String tenantId, String accountId, String currentPeopleId, String threadId, String orgId, FilePart part) {
        CareChatFacade.MediaScope scope =
                careChatFacade.mediaScopeForPatient(tenantId, accountId, currentPeopleId, threadId, orgId);
        return mediaFileService.issue(
                store(tenantId, scope.orgId(), scope.peopleId(), MediaFileService.PATIENT, accountId, part),
                MediaFileService.PORTAL_C);
    }

    public MediaFileDto urlForPatient(String tenantId, String accountId, String fileId) {
        return mediaFileService.issue(forPatient(tenantId, accountId, fileId), MediaFileService.PORTAL_C);
    }

    public MediaFileService.Content contentForPatient(String tenantId, String accountId, String fileId) {
        return mediaFileService.read(forPatient(tenantId, accountId, fileId));
    }

    private MediaFile forStaff(Staff staff, String fileId) {
        MediaFile f = requireInTenant(staff.tenantId(), fileId);
        if (!Objects.equals(staff.orgId(), f.getOrgId())) {
            throw new BusinessException(403, "无权访问该文件");
        }
        assertStaff(staff, f.getPeopleId());
        return f;
    }

    private void assertStaff(Staff staff, String peopleId) {
        if (!StringUtils.hasText(staff.orgId())) {
            throw new BusinessException(403, "无权访问该文件");
        }
        // 令牌里的机构可能已过时，这里再核对一次绑定关系
        if (!staff.tenantAdmin() && staffOrgBindingMapper.countBinding(staff.staffId(), staff.orgId()) <= 0) {
            throw new BusinessException(403, "无权访问该机构");
        }
        if (peopleId != null) {
            archiveAccessService.assertStaffCanAccessPeople(staff.tenantId(), staff.orgId(), peopleId);
        }
    }

    private MediaFile forPatient(String tenantId, String accountId, String fileId) {
        MediaFile f = requireInTenant(tenantId, fileId);
        if (!StringUtils.hasText(f.getPeopleId())
                || accountPatientMapper.findByAccountAndPeople(accountId, f.getPeopleId()) == null) {
            throw new BusinessException(403, "无权访问该文件");
        }
        // 机构侧上传的文件，只有已发到沟通里的才对患者可见
        if (!MediaFileService.PATIENT.equals(f.getUploaderType()) && !careChatFacade.isMediaDelivered(f)) {
            throw new BusinessException(403, "无权访问该文件");
        }
        return f;
    }

    private MediaFile requireInTenant(String tenantId, String fileId) {
        MediaFile f = mediaFileService.find(fileId);
        if (f == null || !Objects.equals(tenantId, f.getTenantId())) {
            throw new BusinessException(404, "文件不存在");
        }
        return f;
    }

    private MediaFile store(String tenantId, String orgId, String peopleId, String type, String uploader, FilePart p) {
        return mediaFileService.store(new MediaFileService.Upload(
                tenantId, orgId, peopleId, p.bizType(), type, uploader, p.fileName(), p.declaredMime(), p.size(), p.source()));
    }
}
