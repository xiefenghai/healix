package com.healix.core.assistant.service;

import com.healix.core.assistant.dto.ServiceEntryDto;
import com.healix.core.carechat.domain.CareChatThread;
import com.healix.core.carechat.mapper.CareChatThreadMapper;
import com.healix.core.identity.domain.StaffProfile;
import com.healix.core.identity.mapper.StaffProfileMapper;
import com.healix.core.org.domain.Organization;
import com.healix.core.org.mapper.OrganizationMapper;
import com.healix.core.patient.domain.PatientCareAssignment;
import com.healix.core.patient.domain.PatientOrgMembership;
import com.healix.core.patient.mapper.PatientCareAssignmentMapper;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 专属服务入口聚合：是否在管、主管机构、主管健管师、人工沟通未读。
 *
 * <p>只读。不创建 care_chat 线程或消息；进入人工沟通仍由前端调用 care-chat/contact。
 * 无租户且未入组时返回 FREE，而不是 400（旧 care-chat 接口会 requireTenantId）。
 */
@Service
@RequiredArgsConstructor
public class CareServiceEntryService {

    private final AssistantAccessGuard accessGuard;
    private final PatientOrgMembershipMapper membershipMapper;
    private final PatientCareAssignmentMapper careAssignmentMapper;
    private final OrganizationMapper organizationMapper;
    private final StaffProfileMapper staffProfileMapper;
    private final CareChatThreadMapper threadMapper;

    public ServiceEntryDto resolve(String accountId, String peopleId) {
        accessGuard.assertOwned(accountId, peopleId);
        List<PatientOrgMembership> memberships = membershipMapper.listActiveByPeople(peopleId);
        ServiceEntryDto dto = new ServiceEntryDto();
        if (memberships == null || memberships.isEmpty()) {
            dto.setInCare(false);
            dto.setMode("FREE");
            dto.setHandoff("JOIN");
            dto.setCtaLabel("了解健管服务");
            return dto;
        }
        dto.setInCare(true);
        dto.setMode("CARE");
        dto.setHandoff("CARE_CHAT");

        PatientOrgMembership picked = memberships.get(0);
        PatientCareAssignment care = null;
        for (PatientOrgMembership m : memberships) {
            PatientCareAssignment a = careAssignmentMapper.find(m.getTenantId(), peopleId);
            if (a != null && StringUtils.hasText(a.getPrimaryOrgId())) {
                String primary = a.getPrimaryOrgId().trim();
                boolean inMembership = memberships.stream().anyMatch(x -> Objects.equals(primary, x.getOrgId()));
                if (inMembership) {
                    care = a;
                    picked = memberships.stream()
                            .filter(x -> Objects.equals(primary, x.getOrgId()))
                            .findFirst()
                            .orElse(m);
                    break;
                }
            }
        }

        String tenantId = picked.getTenantId();
        String orgId = picked.getOrgId();
        dto.setOrgId(orgId);
        Organization org = StringUtils.hasText(orgId) ? organizationMapper.findById(orgId) : null;
        if (org != null) {
            dto.setOrgName(org.getName());
        }

        // 只有主管健管师才展示姓名；没有主管时保持为空，前端用「健康管理团队」
        if (care != null && StringUtils.hasText(care.getPrimaryCareManagerStaffId())) {
            StaffProfile staff = staffProfileMapper.findById(care.getPrimaryCareManagerStaffId());
            if (staff != null) {
                dto.setStaffId(staff.getId());
                dto.setStaffName(staff.getDisplayName());
                dto.setStaffTitle(staff.getTitle());
            }
        }

        // 未读只统计当前就诊人在该机构的线程，家庭账号下其他就诊人的未读不会混进来
        if (StringUtils.hasText(tenantId) && StringUtils.hasText(orgId)) {
            CareChatThread thread = threadMapper.findByOrgPeople(tenantId, orgId, peopleId);
            if (thread != null && thread.getPatientUnreadCount() != null) {
                dto.setUnreadCount(Math.max(0, thread.getPatientUnreadCount()));
            }
        }
        dto.setCtaLabel(StringUtils.hasText(dto.getStaffName()) ? "联系健管师" : "联系健康管理团队");
        return dto;
    }
}
