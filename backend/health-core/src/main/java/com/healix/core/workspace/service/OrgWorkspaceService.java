package com.healix.core.workspace.service;

import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.AuditDetails;
import com.healix.common.util.IdCardCrypto;
import com.healix.common.util.IdCardUtil;
import com.healix.common.util.SnowflakeId;
import com.healix.core.audit.enums.AuditActionEnum;
import com.healix.core.audit.service.AuditService;
import com.healix.core.care.domain.CareTeam;
import com.healix.core.care.domain.CareTeamMember;
import com.healix.core.care.enums.CareTeamMemberTypeEnum;
import com.healix.core.care.mapper.CareTeamMapper;
import com.healix.core.care.mapper.CareTeamMemberMapper;
import com.healix.core.identity.domain.StaffAccount;
import com.healix.core.identity.domain.StaffOrgBinding;
import com.healix.core.identity.domain.StaffProfile;
import com.healix.core.identity.domain.StaffRoleBinding;
import com.healix.core.identity.enums.EnableStatusEnum;
import com.healix.core.identity.enums.StaffRoleEnum;
import com.healix.core.identity.mapper.StaffAccountMapper;
import com.healix.core.identity.mapper.StaffOrgBindingMapper;
import com.healix.core.identity.mapper.StaffProfileMapper;
import com.healix.core.identity.mapper.StaffRoleBindingMapper;
import com.healix.core.identity.support.StaffGender;
import com.healix.core.org.domain.Organization;
import com.healix.core.org.mapper.OrganizationMapper;
import com.healix.core.archive.dto.ArchiveCompletenessDto;
import com.healix.core.archive.dto.DiseaseArchiveViewDto;
import com.healix.core.archive.service.ArchiveCompletenessService;
import com.healix.core.archive.service.BasicArchiveService;
import com.healix.core.archive.service.DiseaseArchiveService;
import com.healix.core.assessment.dto.AssessmentTagView;
import com.healix.core.assessment.support.AssessmentTagAssembler;
import com.healix.core.govern.enums.QuotaKeyEnum;
import com.healix.core.govern.service.QuotaService;
import com.healix.core.patientcard.mapper.AccountPatientMapper;
import com.healix.core.people.domain.PeopleIdentity;
import com.healix.core.people.domain.PeopleProfile;
import com.healix.core.patient.domain.PatientCareAssignment;
import com.healix.core.patient.domain.PatientOrgMembership;
import com.healix.core.patient.enums.MembershipStatusEnum;
import com.healix.core.people.enums.EducationLevelEnum;
import com.healix.core.people.enums.MaritalStatusEnum;
import com.healix.core.people.enums.MobileOwnerEnum;
import com.healix.core.people.support.MobileNumbers;
import com.healix.core.people.support.PeopleNames;
import com.healix.core.people.enums.PeopleIdentityTypeEnum;
import com.healix.core.people.mapper.PeopleIdentityMapper;
import com.healix.core.people.mapper.PeopleProfileMapper;
import com.healix.core.people.support.DiseaseCodeLabels;
import com.healix.core.identity.service.IdentityService;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import com.healix.core.patient.mapper.PatientCareAssignmentMapper;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import com.healix.core.portal.enums.PortalEnum;
import com.healix.core.workspace.domain.StaffPatientWatch;
import com.healix.core.workspace.dto.CareTeamDeleteImpact;
import com.healix.core.workspace.dto.CareTeamListItem;
import com.healix.common.result.PageResult;
import com.healix.core.workspace.dto.OrgPatientListItem;
import com.healix.core.workspace.dto.OrgPatientListStats;
import com.healix.core.workspace.dto.OrgStaffItem;
import com.healix.core.workspace.mapper.StaffPatientWatchMapper;
import com.healix.core.followup.service.FollowupScheduleService;
import com.healix.core.worktask.service.WorkspaceTaskGenerator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import com.healix.core.reward.service.RewardQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Service
@RequiredArgsConstructor
public class OrgWorkspaceService {

    private final OrganizationMapper organizationMapper;
    private final StaffAccountMapper staffAccountMapper;
    private final StaffProfileMapper staffProfileMapper;
    private final StaffOrgBindingMapper staffOrgBindingMapper;
    private final StaffRoleBindingMapper staffRoleBindingMapper;
    private final CareTeamMapper careTeamMapper;
    private final CareTeamMemberMapper careTeamMemberMapper;
    private final PeopleProfileMapper peopleProfileMapper;
    private final PeopleIdentityMapper peopleIdentityMapper;
    private final PatientOrgMembershipMapper membershipMapper;
    private final BasicArchiveService basicArchiveService;
    private final DiseaseArchiveService diseaseArchiveService;
    private final ArchiveCompletenessService archiveCompletenessService;
    private final AssessmentTagAssembler assessmentTagAssembler;
    private final PatientCareAssignmentMapper careAssignmentMapper;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final IdCardCrypto idCardCrypto;
    private final AccountPatientMapper accountPatientMapper;
    private final ObjectProvider<WorkspaceTaskGenerator> workspaceTaskGenerator;
    private final ObjectProvider<FollowupScheduleService> followupScheduleService;
    private final QuotaService quotaService;
    private final StaffPatientWatchMapper staffPatientWatchMapper;
    private final ObjectProvider<RewardQueryService> rewardQueryService;

    public void requireOrgWorkspaceAccess(String orgId) {
        String tenantId = requireTenantId();
        Organization org = organizationMapper.findById(orgId);
        if (org == null || !tenantId.equals(org.getTenantId())) {
            throw new BusinessException(404, "机构不存在");
        }
        if (isTenantAdmin()) {
            return;
        }
        String staffId = requireStaffId();
        if (staffOrgBindingMapper.countBinding(staffId, orgId) <= 0) {
            throw new BusinessException(403, "无权访问该机构");
        }
        Set<String> roles = currentRoles();
        if (!roles.contains(StaffRoleEnum.CARE_MANAGER.name())
                && !roles.contains(StaffRoleEnum.DOCTOR.name())
                && !roles.contains(StaffRoleEnum.TENANT_ADMIN.name())) {
            throw new BusinessException(403, "需要健管师或医生角色");
        }
    }

    public List<OrgStaffItem> listOrgStaff(String orgId, String roleCode, String keyword) {
        requireOrgWorkspaceAccess(orgId);
        LinkedHashSet<String> staffIds = new LinkedHashSet<>();
        for (StaffOrgBinding binding : staffOrgBindingMapper.listByOrg(orgId)) {
            staffIds.add(binding.getStaffId());
        }
        // 租户管理员默认无机构绑定，但仍可担任主责健管师 / 入组
        staffIds.addAll(
                staffRoleBindingMapper.listStaffIdsByTenantAndRole(
                        requireTenantId(), StaffRoleEnum.TENANT_ADMIN.name()));
        if (staffIds.isEmpty()) {
            return List.of();
        }
        Map<String, List<String>> rolesByStaff = loadRoles(new ArrayList<>(staffIds));
        List<OrgStaffItem> items = new ArrayList<>();
        for (String staffId : staffIds) {
            List<String> roles = rolesByStaff.getOrDefault(staffId, List.of());
            boolean eligible =
                    roles.contains(StaffRoleEnum.CARE_MANAGER.name())
                            || roles.contains(StaffRoleEnum.DOCTOR.name())
                            || roles.contains(StaffRoleEnum.TENANT_ADMIN.name());
            if (!eligible) {
                continue;
            }
            if (StringUtils.hasText(roleCode) && !roles.contains(roleCode)) {
                continue;
            }
            StaffProfile profile = staffProfileMapper.findById(staffId);
            if (profile == null) {
                continue;
            }
            StaffAccount account = staffAccountMapper.findById(profile.getAccountId());
            if (account == null) {
                continue;
            }
            if (StringUtils.hasText(keyword)) {
                String q = keyword.trim();
                boolean hit = (profile.getDisplayName() != null && profile.getDisplayName().contains(q))
                        || (account.getUsername() != null && account.getUsername().contains(q));
                if (!hit) {
                    continue;
                }
            }
            OrgStaffItem item = new OrgStaffItem();
            item.setStaffId(staffId);
            item.setAccountId(account.getId());
            item.setUsername(account.getUsername());
            item.setDisplayName(profile.getDisplayName());
            item.setMobile(profile.getMobile());
            item.setTitle(profile.getTitle());
            item.setGender(profile.getGender());
            item.setStatus(account.getStatus());
            item.setRoles(roles);
            item.setCreatedAt(profile.getGmtCreated());
            items.add(item);
        }
        return items;
    }

    @Transactional
    public OrgStaffItem createOrgStaff(
            String orgId,
            String username,
            String password,
            String displayName,
            String mobile,
            String title,
            String gender,
            String roleCode,
            String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        String tenantId = requireTenantId();
        if (!StaffRoleEnum.CARE_MANAGER.name().equals(roleCode)
                && !StaffRoleEnum.DOCTOR.name().equals(roleCode)) {
            throw new BusinessException(400, "角色只能是健管师或医生");
        }
        if (!StringUtils.hasText(username) || !StringUtils.hasText(password) || !StringUtils.hasText(displayName)) {
            throw new BusinessException(400, "请填写用户名、密码和姓名");
        }
        if (password.length() < 8) {
            throw new BusinessException(400, "密码至少 8 位");
        }
        if (staffAccountMapper.findByUsername(username.trim()) != null) {
            throw new BusinessException(409, "员工用户名已存在");
        }
        quotaService.assertAvailable(tenantId, QuotaKeyEnum.STAFF_TOTAL, 1);
        StaffAccount account = new StaffAccount();
        account.setUsername(username.trim());
        account.setPasswordHash(passwordEncoder.encode(password));
        account.setStatus(EnableStatusEnum.ACTIVE.name());
        EntityMeta.onCreate(account);
        staffAccountMapper.insert(account);

        StaffProfile profile = new StaffProfile();
        profile.setTenantId(tenantId);
        profile.setAccountId(account.getId());
        profile.setDisplayName(displayName.trim());
        profile.setMobile(blankToNull(mobile));
        profile.setTitle(blankToNull(title));
        profile.setGender(StaffGender.normalizeOptional(gender));
        EntityMeta.onCreate(profile);
        staffProfileMapper.insert(profile);

        StaffRoleBinding role = new StaffRoleBinding();
        role.setTenantId(tenantId);
        role.setStaffId(profile.getId());
        role.setRoleCode(roleCode);
        role.setOrgId(null);
        EntityMeta.onCreate(role);
        staffRoleBindingMapper.insert(role);

        StaffOrgBinding binding = new StaffOrgBinding();
        binding.setTenantId(tenantId);
        binding.setStaffId(profile.getId());
        binding.setOrgId(orgId);
        binding.setIsDefault(1);
        EntityMeta.onCreate(binding);
        staffOrgBindingMapper.insert(binding);

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                tenantId,
                AuditActionEnum.ORG_STAFF_CREATE.name(),
                "staff_account",
                String.valueOf(account.getId()),
                null,
                AuditDetails.of("staffId", profile.getId(), "orgId", orgId, "roleCode", roleCode));

        OrgStaffItem item = new OrgStaffItem();
        item.setStaffId(profile.getId());
        item.setAccountId(account.getId());
        item.setUsername(account.getUsername());
        item.setDisplayName(profile.getDisplayName());
        item.setMobile(profile.getMobile());
        item.setTitle(profile.getTitle());
        item.setGender(profile.getGender());
        item.setStatus(account.getStatus());
        item.setRoles(List.of(roleCode));
        item.setCreatedAt(profile.getGmtCreated());
        return item;
    }

    @Transactional
    public void unbindOrgStaff(String orgId, String staffId, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        String tenantId = requireTenantId();
        StaffProfile profile = staffProfileMapper.findById(staffId);
        if (profile == null || !tenantId.equals(profile.getTenantId())) {
            throw new BusinessException(404, "员工不存在");
        }
        if (staffOrgBindingMapper.countBinding(staffId, orgId) <= 0) {
            throw new BusinessException(404, "员工未绑定该机构");
        }
        if (careTeamMemberMapper.countPrimaryTeamsForStaff(orgId, staffId) > 0) {
            throw new BusinessException(403, "该员工仍是健管组主责，请先更换主责后再解绑");
        }
        LocalDateTime now = LocalDateTime.now();
        staffOrgBindingMapper.softDeleteByStaffAndOrg(staffId, orgId, now, now);
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                tenantId,
                AuditActionEnum.ORG_STAFF_UNBIND.name(),
                "staff_org",
                String.valueOf(staffId),
                null,
                AuditDetails.of("orgId", orgId));
    }

    public List<CareTeamListItem> listCareTeams(String orgId, String keyword) {
        requireOrgWorkspaceAccess(orgId);
        List<CareTeam> teams = careTeamMapper.listByOrg(orgId, blankToNull(keyword));
        List<CareTeamListItem> items = new ArrayList<>();
        for (CareTeam team : teams) {
            CareTeamListItem item = toTeamItem(team);
            items.add(item);
        }
        return items;
    }

    /**
     * 分配患者用的健管组列表：租户管理员（机构侧超级/管理员）看全部；普通健管师只看自己主责的组。
     */
    public List<CareTeamListItem> listAssignableCareTeams(String orgId, String keyword) {
        requireOrgWorkspaceAccess(orgId);
        if (isTenantAdmin()) {
            return listCareTeams(orgId, keyword);
        }
        String staffId = requireStaffId();
        List<CareTeam> teams = careTeamMapper.listByPrimaryCareManager(orgId, staffId);
        String kw = blankToNull(keyword);
        List<CareTeamListItem> items = new ArrayList<>();
        for (CareTeam team : teams) {
            if (kw != null) {
                String name = team.getName() == null ? "" : team.getName();
                String code = team.getTeamCode() == null ? "" : team.getTeamCode();
                if (!name.contains(kw) && !code.contains(kw)) {
                    continue;
                }
            }
            items.add(toTeamItem(team));
        }
        return items;
    }

    public CareTeamListItem getCareTeam(String orgId, String teamId) {
        requireOrgWorkspaceAccess(orgId);
        return toTeamItem(requireTeamInOrg(orgId, teamId));
    }

    @Transactional
    public CareTeamListItem createCareTeam(
            String orgId,
            String name,
            String primaryCareManagerStaffId,
            String primaryDoctorStaffId,
            String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        String tenantId = requireTenantId();
        if (!StringUtils.hasText(name)) {
            throw new BusinessException(400, "请填写名称");
        }
        if (primaryCareManagerStaffId == null) {
            throw new BusinessException(400, "请选择主责健管师");
        }
        assertOrgClinicalStaff(orgId, primaryCareManagerStaffId, StaffRoleEnum.CARE_MANAGER);
        if (primaryDoctorStaffId != null) {
            assertOrgClinicalStaff(orgId, primaryDoctorStaffId, StaffRoleEnum.DOCTOR);
        }
        String trimmedName = name.trim();
        assertCareTeamNameUnique(orgId, trimmedName, null);
        CareTeam team = new CareTeam();
        team.setTenantId(tenantId);
        team.setOrgId(orgId);
        team.setTeamCode(SnowflakeId.nextCode("02", 32));
        team.setName(trimmedName);
        team.setPrimaryCareManagerStaffId(primaryCareManagerStaffId);
        team.setPrimaryDoctorStaffId(primaryDoctorStaffId);
        team.setStatus(EnableStatusEnum.ACTIVE.name());
        EntityMeta.onCreate(team);
        careTeamMapper.insert(team);

        ensureStaffMember(team, primaryCareManagerStaffId);
        if (primaryDoctorStaffId != null) {
            ensureStaffMember(team, primaryDoctorStaffId);
        }

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                tenantId,
                AuditActionEnum.CARE_TEAM_CREATE.name(),
                "care_team",
                String.valueOf(team.getId()),
                null,
                AuditDetails.of("name", team.getName()));
        return toTeamItem(team);
    }

    @Transactional
    public CareTeamListItem updateCareTeamName(String orgId, String teamId, String name, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        if (!StringUtils.hasText(name)) {
            throw new BusinessException(400, "请填写名称");
        }
        String trimmedName = name.trim();
        assertCareTeamNameUnique(orgId, trimmedName, teamId);
        team.setName(trimmedName);
        EntityMeta.onUpdate(team);
        careTeamMapper.update(team);
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.CARE_TEAM_UPDATE.name(),
                "care_team",
                String.valueOf(teamId),
                null,
                AuditDetails.of("name", team.getName()));
        return toTeamItem(team);
    }

    /** 删除前影响预览：患者数 + 未完成待办数（档案/方案不删，仅解除组关联）。 */
    public CareTeamDeleteImpact previewCareTeamDelete(String orgId, String teamId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        List<String> patientIds = listPatientIdsInTeam(teamId);
        long openTasks = 0L;
        WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
        if (gen != null && !patientIds.isEmpty()) {
            openTasks = gen.countOpenTasks(orgId, patientIds);
        }
        return new CareTeamDeleteImpact(
                team.getId(),
                team.getName(),
                patientIds.size(),
                (int) Math.min(openTasks, Integer.MAX_VALUE));
    }

    /**
     * 软删除健管组：患者进公共池；未完成待办清空处理人进入待认领；档案/方案等历史数据保留。
     *
     * @param confirmName 须与组名完全一致（防误触）
     */
    @Transactional
    public void deleteCareTeam(String orgId, String teamId, String confirmName, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        String expected = team.getName() == null ? "" : team.getName().trim();
        if (!StringUtils.hasText(confirmName) || !expected.equals(confirmName.trim())) {
            throw new BusinessException(400, "请输入正确的健管组名称以确认删除");
        }

        List<String> patientIds = listPatientIdsInTeam(teamId);
        // 1) 患者解绑进公共池（软删 PATIENT 成员）；不清档案/方案
        LocalDateTime now = LocalDateTime.now();
        for (String peopleId : patientIds) {
            clearCareAssignmentPrimary(team.getTenantId(), peopleId);
        }
        // 2) 未完成待办：清空 assignee，保持 OPEN（公共池待认领）——先于成员软删，便于按 people 更新
        WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
        if (gen != null && !patientIds.isEmpty()) {
            gen.onCareTeamDeletedReleaseToPublic(orgId, patientIds);
        }
        // 3) 软删全部成员（患者 + 员工）与健管组本身；不物理删除患者档案/方案
        EntityMeta.onSoftDelete(team);
        careTeamMemberMapper.softDeleteByTeam(teamId, team.getGmtDeleted(), team.getGmtModified());
        careTeamMapper.softDelete(teamId, team.getGmtDeleted(), team.getGmtModified());

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.CARE_TEAM_DELETE.name(),
                "care_team",
                String.valueOf(teamId),
                null,
                AuditDetails.of(
                        "name",
                        expected,
                        "patientCount",
                        patientIds.size(),
                        "releasedToPublic",
                        true,
                        "at",
                        now.toString()));
    }

    private List<String> listPatientIdsInTeam(String teamId) {
        List<String> ids = new ArrayList<>();
        for (CareTeamMember member : careTeamMemberMapper.listByTeam(teamId)) {
            if (member != null
                    && CareTeamMemberTypeEnum.PATIENT.matches(member.getMemberType())
                    && StringUtils.hasText(member.getPeopleId())) {
                ids.add(member.getPeopleId());
            }
        }
        return ids;
    }

    /** 解除主责健管师绑定，机构归属保留（患者仍属本机构，仅未分组）。 */
    private void clearCareAssignmentPrimary(String tenantId, String peopleId) {
        if (!StringUtils.hasText(tenantId) || !StringUtils.hasText(peopleId)) {
            return;
        }
        PatientCareAssignment assignment = careAssignmentMapper.find(tenantId, peopleId);
        if (assignment == null) {
            return;
        }
        assignment.setPrimaryCareManagerStaffId(null);
        EntityMeta.onUpdate(assignment);
        careAssignmentMapper.update(assignment);
    }

    @Transactional
    public CareTeamListItem changePrimary(
            String orgId,
            String teamId,
            String primaryCareManagerStaffId,
            String primaryDoctorStaffId,
            String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        if (primaryCareManagerStaffId == null) {
            throw new BusinessException(400, "请选择主责健管师");
        }
        assertOrgClinicalStaff(orgId, primaryCareManagerStaffId, StaffRoleEnum.CARE_MANAGER);
        if (primaryDoctorStaffId != null) {
            assertOrgClinicalStaff(orgId, primaryDoctorStaffId, StaffRoleEnum.DOCTOR);
        }
        boolean cmChanged = !primaryCareManagerStaffId.equals(team.getPrimaryCareManagerStaffId());
        String oldCm = team.getPrimaryCareManagerStaffId();
        team.setPrimaryCareManagerStaffId(primaryCareManagerStaffId);
        team.setPrimaryDoctorStaffId(primaryDoctorStaffId);
        EntityMeta.onUpdate(team);
        careTeamMapper.update(team);
        ensureStaffMember(team, primaryCareManagerStaffId);
        if (primaryDoctorStaffId != null) {
            ensureStaffMember(team, primaryDoctorStaffId);
        }
        if (cmChanged) {
            syncCareAssignmentForTeamPatients(team);
            WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
            if (gen != null) {
                for (CareTeamMember member : careTeamMemberMapper.listByTeam(team.getId())) {
                    if (CareTeamMemberTypeEnum.PATIENT.matches(member.getMemberType())) {
                        gen.onPrimaryCareManagerChanged(
                                orgId, member.getPeopleId(), oldCm, primaryCareManagerStaffId);
                    }
                }
            }
        }
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.CARE_TEAM_PRIMARY_CHANGE.name(),
                "care_team",
                String.valueOf(teamId),
                null,
                AuditDetails.of("primaryCareManagerStaffId", primaryCareManagerStaffId));
        return toTeamItem(team);
    }

    public List<CareTeamMember> listMembers(String orgId, String teamId) {
        requireOrgWorkspaceAccess(orgId);
        requireTeamInOrg(orgId, teamId);
        return careTeamMemberMapper.listByTeam(teamId);
    }

    @Transactional
    public CareTeamMember addMember(
            String orgId, String teamId, String memberType, String staffId, String patientId, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        CareTeamMemberTypeEnum type = CareTeamMemberTypeEnum.valueOf(memberType);
        if (type == CareTeamMemberTypeEnum.STAFF) {
            if (staffId == null) {
                throw new BusinessException(400, "请选择员工");
            }
            assertOrgClinicalStaff(orgId, staffId, null);
            CareTeamMember existing = careTeamMemberMapper.findStaff(teamId, staffId);
            if (existing != null) {
                return existing;
            }
            CareTeamMember member = newStaffMember(team, staffId);
            careTeamMemberMapper.insert(member);
            auditAddMember(actorAccountId, teamId, member);
            return member;
        }
        if (patientId == null) {
            throw new BusinessException(400, "请选择患者");
        }
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, patientId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(400, "患者须先成为本机构有效成员");
        }
        CareTeamMember existingInOrg = careTeamMemberMapper.findPeopleInOrg(orgId, patientId);
        if (existingInOrg != null) {
            throw new BusinessException(400, "该患者已在本机构的其他健管组中");
        }
        CareTeamMember member = new CareTeamMember();
        member.setTenantId(team.getTenantId());
        member.setOrgId(orgId);
        member.setTeamId(teamId);
        member.setMemberType(CareTeamMemberTypeEnum.PATIENT.name());
        member.setPeopleId(patientId);
        EntityMeta.onCreate(member);
        member.setJoinedAt(member.getGmtCreated());
        careTeamMemberMapper.insert(member);
        upsertCareAssignment(team.getTenantId(), patientId, orgId, team.getPrimaryCareManagerStaffId());
        auditAddMember(actorAccountId, teamId, member);
        WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
        if (gen != null) {
            StaffProfile actor = staffProfileMapper.findByAccountAndTenant(actorAccountId, team.getTenantId());
            gen.onPatientJoinedTeam(
                    team.getTenantId(),
                    orgId,
                    patientId,
                    team.getPrimaryCareManagerStaffId(),
                    actor == null ? null : actor.getId());
        }
        return member;
    }

    /**
     * 将患者加入或变更到指定健管组（机构内一人仅属一组）。
     *
     * <p>已在目标组则幂等返回；从其他组迁出时不关闭待办，仅按新主责重派。
     */
    @Transactional
    public OrgPatientListItem changePatientCareTeam(
            String orgId, String peopleId, String targetTeamId, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        if (!StringUtils.hasText(peopleId) || !StringUtils.hasText(targetTeamId)) {
            throw new BusinessException(400, "请选择患者与健管组");
        }
        CareTeam target = requireTeamInOrg(orgId, targetTeamId);
        assertCanAssignPatientToTeam(target);
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(400, "患者须先成为本机构有效成员");
        }

        CareTeamMember existing = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        if (existing != null && targetTeamId.equals(existing.getTeamId())) {
            return getOrgPatient(orgId, peopleId);
        }

        String fromTeamId = existing == null ? null : existing.getTeamId();
        String oldCmStaffId = null;
        if (existing != null) {
            CareTeam fromTeam = careTeamMapper.findById(existing.getTeamId());
            if (fromTeam != null) {
                oldCmStaffId = fromTeam.getPrimaryCareManagerStaffId();
            }
            // 不调用 onPatientLeftTeam：离组会过期全部待办，换组只需重派
            EntityMeta.onSoftDelete(existing);
            careTeamMemberMapper.softDelete(
                    existing.getId(), existing.getGmtDeleted(), existing.getGmtModified());
        }

        CareTeamMember member = new CareTeamMember();
        member.setTenantId(target.getTenantId());
        member.setOrgId(orgId);
        member.setTeamId(targetTeamId);
        member.setMemberType(CareTeamMemberTypeEnum.PATIENT.name());
        member.setPeopleId(peopleId);
        EntityMeta.onCreate(member);
        member.setJoinedAt(member.getGmtCreated());
        careTeamMemberMapper.insert(member);
        upsertCareAssignment(
                target.getTenantId(), peopleId, orgId, target.getPrimaryCareManagerStaffId());

        WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
        if (gen != null) {
            StaffProfile actor = staffProfileMapper.findByAccountAndTenant(actorAccountId, target.getTenantId());
            String actorStaffId = actor == null ? null : actor.getId();
            if (fromTeamId == null) {
                gen.onPatientJoinedTeam(
                        target.getTenantId(),
                        orgId,
                        peopleId,
                        target.getPrimaryCareManagerStaffId(),
                        actorStaffId);
            } else {
                gen.onPatientMovedTeam(
                        orgId, peopleId, oldCmStaffId, target.getPrimaryCareManagerStaffId());
            }
        }

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                fromTeamId == null
                        ? AuditActionEnum.CARE_TEAM_MEMBER_ADD.name()
                        : AuditActionEnum.CARE_TEAM_MEMBER_MOVE.name(),
                "care_team_member",
                String.valueOf(member.getId()),
                peopleId,
                AuditDetails.of(
                        "teamId",
                        targetTeamId,
                        "fromTeamId",
                        fromTeamId,
                        "memberType",
                        CareTeamMemberTypeEnum.PATIENT.name()));
        return getOrgPatient(orgId, peopleId);
    }

    @Transactional
    public void removeMember(String orgId, String teamId, String memberId, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        CareTeam team = requireTeamInOrg(orgId, teamId);
        CareTeamMember member = careTeamMemberMapper.findById(memberId);
        if (member == null || !teamId.equals(member.getTeamId())) {
            throw new BusinessException(404, "成员不存在");
        }
        if (CareTeamMemberTypeEnum.STAFF.matches(member.getMemberType())
                && team.getPrimaryCareManagerStaffId().equals(member.getStaffId())) {
            throw new BusinessException(403, "不能直接移除主责健管师，请先更换主责");
        }
        if (CareTeamMemberTypeEnum.STAFF.matches(member.getMemberType())
                && team.getPrimaryDoctorStaffId() != null
                && team.getPrimaryDoctorStaffId().equals(member.getStaffId())) {
            team.setPrimaryDoctorStaffId(null);
            EntityMeta.onUpdate(team);
            careTeamMapper.update(team);
        }
        EntityMeta.onSoftDelete(member);
        careTeamMemberMapper.softDelete(memberId, member.getGmtDeleted(), member.getGmtModified());
        if (CareTeamMemberTypeEnum.PATIENT.matches(member.getMemberType())) {
            WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
            if (gen != null) {
                gen.onPatientLeftTeam(orgId, member.getPeopleId());
            }
        }
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.CARE_TEAM_MEMBER_REMOVE.name(),
                "care_team_member",
                String.valueOf(memberId),
                null,
                AuditDetails.of("teamId", teamId));
    }

    public List<OrgPatientListItem> listOrgPatients(
            String orgId, String keyword, String careTeamId, Boolean unassigned) {
        return listOrgPatients(orgId, keyword, careTeamId, unassigned, null);
    }

    public List<OrgPatientListItem> listOrgPatients(
            String orgId, String keyword, String careTeamId, Boolean unassigned, Boolean watched) {
        requireOrgWorkspaceAccess(orgId);
        return listOrgPatientsInternal(orgId, keyword, careTeamId, unassigned, watched, true, true);
    }

    /**
     * 机构患者分页列表：先按条件筛全量，再切片并只给当前页补评估标签 / 火苗。
     */
    public PageResult<OrgPatientListItem> pageOrgPatients(
            String orgId,
            String keyword,
            String careTeamId,
            Boolean unassigned,
            Boolean watched,
            int page,
            int size) {
        return pageOrgPatients(orgId, keyword, careTeamId, unassigned, watched, null, page, size);
    }

    /**
     * 机构患者分页列表：先按条件筛全量，再切片并只给当前页补评估标签 / 火苗。
     *
     * @param diseaseCode 病种 code（如 diabetes）；按病种档案展示名匹配，兼容同病种别名
     */
    public PageResult<OrgPatientListItem> pageOrgPatients(
            String orgId,
            String keyword,
            String careTeamId,
            Boolean unassigned,
            Boolean watched,
            String diseaseCode,
            int page,
            int size) {
        return pageOrgPatients(
                orgId, keyword, careTeamId, unassigned, watched, diseaseCode, null, page, size);
    }

    /**
     * 机构患者分页列表：先按条件筛全量，再切片并只给当前页补评估标签 / 火苗。
     *
     * @param diseaseCode 病种 code（如 diabetes）；按病种档案展示名匹配，兼容同病种别名
     * @param restrictPeopleIds 非空时只保留这些患者；用于高风险 Tab 与依从看板口径对齐
     */
    public PageResult<OrgPatientListItem> pageOrgPatients(
            String orgId,
            String keyword,
            String careTeamId,
            Boolean unassigned,
            Boolean watched,
            String diseaseCode,
            Collection<String> restrictPeopleIds,
            int page,
            int size) {
        requireOrgWorkspaceAccess(orgId);
        int safePage = Math.max(1, page);
        int safeSize = Math.min(100, Math.max(1, size));
        List<OrgPatientListItem> all =
                listOrgPatientsInternal(orgId, keyword, careTeamId, unassigned, watched, true, false);
        if (StringUtils.hasText(diseaseCode)) {
            String wantLabel = DiseaseCodeLabels.label(diseaseCode.trim());
            if (!StringUtils.hasText(wantLabel)) {
                all = List.of();
            } else {
                all = all.stream()
                        .filter(item -> item.getDiseaseLabels() != null
                                && item.getDiseaseLabels().stream().anyMatch(wantLabel::equals))
                        .toList();
            }
        }
        if (restrictPeopleIds != null) {
            if (restrictPeopleIds.isEmpty()) {
                all = List.of();
            } else {
                Set<String> allow = new HashSet<>(restrictPeopleIds);
                all = all.stream().filter(item -> allow.contains(item.getPeopleId())).toList();
            }
        }
        int total = all.size();
        int from = (safePage - 1) * safeSize;
        if (from >= total) {
            return new PageResult<>(total, List.of());
        }
        int to = Math.min(total, from + safeSize);
        List<OrgPatientListItem> pageItems = new ArrayList<>(all.subList(from, to));
        Map<String, String> tenantOf = new HashMap<>();
        for (OrgPatientListItem item : pageItems) {
            PeopleProfile p = peopleProfileMapper.findById(item.getPeopleId());
            if (p != null && StringUtils.hasText(p.getTenantId())) {
                tenantOf.put(item.getPeopleId(), p.getTenantId());
            }
        }
        fillAssessmentTags(pageItems, tenantOf);
        fillStreakDays(pageItems);
        return new PageResult<>(total, pageItems);
    }

    /** 列表顶栏 KPI：在管 / 未入组 / 关注 / 本月与今日新增 / C 端激活 / 环比（不拉档案详情）。 */
    public OrgPatientListStats orgPatientStats(String orgId) {
        requireOrgWorkspaceAccess(orgId);
        Set<String> watchedPeopleIds = currentWatchPeopleIds(orgId);
        LocalDate today = LocalDate.now();
        YearMonth month = YearMonth.from(today);
        YearMonth lastMonth = month.minusMonths(1);
        LocalDate monthStart = month.atDay(1);
        long total = 0;
        long unassigned = 0;
        long watched = 0;
        long monthNew = 0;
        long todayNew = 0;
        long lastMonthNew = 0;
        long totalLastMonth = 0;
        List<String> peopleIds = new ArrayList<>();
        for (PatientOrgMembership m : membershipMapper.listActiveByOrg(orgId)) {
            if (peopleProfileMapper.findById(m.getPeopleId()) == null) {
                continue;
            }
            total++;
            peopleIds.add(m.getPeopleId());
            CareTeamMember teamMember = careTeamMemberMapper.findPeopleInOrg(orgId, m.getPeopleId());
            if (teamMember == null) {
                unassigned++;
            }
            if (watchedPeopleIds.contains(m.getPeopleId())) {
                watched++;
            }
            if (m.getJoinedAt() != null) {
                LocalDate joinedDay = m.getJoinedAt().toLocalDate();
                YearMonth joinedMonth = YearMonth.from(joinedDay);
                if (joinedMonth.equals(month)) {
                    monthNew++;
                } else if (joinedMonth.equals(lastMonth)) {
                    lastMonthNew++;
                }
                if (joinedDay.equals(today)) {
                    todayNew++;
                }
                // 上月末在管：入组日早于本月 1 日
                if (joinedDay.isBefore(monthStart)) {
                    totalLastMonth++;
                }
            } else {
                // 无入组时间按存量计，避免环比被低估
                totalLastMonth++;
            }
        }
        long clientLinked = 0;
        if (!peopleIds.isEmpty()) {
            clientLinked = accountPatientMapper.listLinkedPeopleIds(peopleIds).stream().distinct().count();
        }
        Double totalMomPct = null;
        if (totalLastMonth > 0) {
            totalMomPct = Math.round((total - totalLastMonth) * 1000.0 / totalLastMonth) / 10.0;
        }
        return new OrgPatientListStats(
                total, unassigned, watched, monthNew, todayNew, clientLinked, totalMomPct, lastMonthNew);
    }

    /**
     * 系统 / Job 用：不依赖 {@link RequestContext}，只校验机构属于给定租户。
     *
     * <p>平台定时任务禁止挂登录态；依从日快照等需要同一套患者宇宙时走这里。
     */
    public List<OrgPatientListItem> listOrgPatientsSystem(
            String tenantId, String orgId, String keyword, String careTeamId, Boolean unassigned) {
        Organization org = organizationMapper.findById(orgId);
        if (org == null || !tenantId.equals(org.getTenantId())) {
            throw new BusinessException(404, "机构不存在");
        }
        return listOrgPatientsInternal(orgId, keyword, careTeamId, unassigned, null, false, true);
    }

    /**
     * 患者沟通收件箱用的轻量患者列表：只含姓名、性别生日、健管组和 C 端绑定状态。
     *
     * @param visible (peopleId, careTeamId) → 是否纳入；未入组时 careTeamId 为 null
     */
    public List<OrgPatientListItem> listPatientsForCareChat(
            String orgId, BiPredicate<String, String> visible) {
        requireOrgWorkspaceAccess(orgId);
        Map<String, CareTeam> teams = new HashMap<>();
        for (CareTeam team : careTeamMapper.listByOrg(orgId, null)) {
            teams.put(team.getId(), team);
        }
        Map<String, CareTeam> teamOfPeople = new HashMap<>();
        for (CareTeamMember member : careTeamMemberMapper.listPatientsByOrg(orgId)) {
            CareTeam team = teams.get(member.getTeamId());
            if (team != null) {
                teamOfPeople.putIfAbsent(member.getPeopleId(), team);
            }
        }
        List<OrgPatientListItem> items = new ArrayList<>();
        for (PatientOrgMembership m : membershipMapper.listActiveByOrg(orgId)) {
            CareTeam team = teamOfPeople.get(m.getPeopleId());
            if (!visible.test(m.getPeopleId(), team == null ? null : team.getId())) {
                continue;
            }
            PeopleProfile p = peopleProfileMapper.findById(m.getPeopleId());
            if (p == null) {
                continue;
            }
            backfillDemographicsFromIdentity(p, peopleIdentityMapper.findPrimaryMask(p.getId()));
            OrgPatientListItem item = new OrgPatientListItem();
            item.setPeopleId(p.getId());
            item.setDisplayName(p.getDisplayName());
            item.setGender(p.getGender());
            item.setBirthday(p.getBirthday());
            if (team != null) {
                item.setCareTeamId(team.getId());
                item.setCareTeamName(team.getName());
            }
            item.setClientLinked(accountPatientMapper.countByPeople(p.getId()) > 0);
            items.add(item);
        }
        return items;
    }

    private List<OrgPatientListItem> listOrgPatientsInternal(
            String orgId,
            String keyword,
            String careTeamId,
            Boolean unassigned,
            Boolean watched,
            boolean fillWatch,
            boolean fillExtras) {
        Set<String> watchedPeopleIds = fillWatch ? currentWatchPeopleIds(orgId) : Set.of();
        List<PatientOrgMembership> memberships = membershipMapper.listActiveByOrg(orgId);
        List<OrgPatientListItem> items = new ArrayList<>();
        Map<String, String> tenantOf = new HashMap<>();
        for (PatientOrgMembership m : memberships) {
            PeopleProfile p = peopleProfileMapper.findById(m.getPeopleId());
            if (p == null) {
                continue;
            }
            if (StringUtils.hasText(keyword)) {
                String raw = keyword.trim();
                boolean hitName = p.getDisplayName() != null && p.getDisplayName().contains(raw);
                boolean hitPinyin = IdentityService.matchesNamePinyin(p.getNamePinyin(), raw);
                boolean hitMobile =
                        p.getMobile() != null && p.getMobile().contains(raw);
                if (!hitName && !hitPinyin && !hitMobile) {
                    continue;
                }
            }
            CareTeamMember teamMember = careTeamMemberMapper.findPeopleInOrg(orgId, p.getId());
            if (Boolean.TRUE.equals(unassigned) && teamMember != null) {
                continue;
            }
            if (careTeamId != null) {
                if (teamMember == null || !careTeamId.equals(teamMember.getTeamId())) {
                    continue;
                }
            }
            boolean isWatched = watchedPeopleIds.contains(p.getId());
            if (Boolean.TRUE.equals(watched) && !isWatched) {
                continue;
            }
            OrgPatientListItem item = toPatientItem(p, m, teamMember, false);
            tenantOf.put(p.getId(), p.getTenantId());
            if (fillWatch) {
                item.setWatched(isWatched);
            }
            items.add(item);
        }
        if (fillExtras) {
            fillAssessmentTags(items, tenantOf);
            if (fillWatch) {
                fillStreakDays(items);
            }
        }
        return items;
    }

    /** 评估标签只读最新结果表，按租户批量取，避免列表 N+1。 */
    private void fillAssessmentTags(List<OrgPatientListItem> items, Map<String, String> tenantOf) {
        Map<String, List<OrgPatientListItem>> byTenant = new HashMap<>();
        for (OrgPatientListItem item : items) {
            String tenantId = tenantOf.get(item.getPeopleId());
            if (StringUtils.hasText(tenantId)) {
                byTenant.computeIfAbsent(tenantId, k -> new ArrayList<>()).add(item);
            }
        }
        byTenant.forEach((tenantId, group) -> {
            try {
                Map<String, List<AssessmentTagView>> tags = assessmentTagAssembler.assembleBatch(
                        tenantId, group.stream().map(OrgPatientListItem::getPeopleId).toList());
                group.forEach(i -> i.setAssessmentTags(tags.getOrDefault(i.getPeopleId(), List.of())));
            } catch (Exception ignored) {
                group.forEach(i -> i.setAssessmentTags(List.of()));
            }
        });
    }

    private void fillStreakDays(List<OrgPatientListItem> items) {
        RewardQueryService rewards = rewardQueryService.getIfAvailable();
        if (rewards == null || items.isEmpty()) {
            return;
        }
        Map<String, RewardQueryService.PatientBrief> briefs = rewards.patientBriefs(
                requireTenantId(), items.stream().map(OrgPatientListItem::getPeopleId).toList());
        items.forEach(i -> {
            RewardQueryService.PatientBrief b = briefs.get(i.getPeopleId());
            if (b != null) {
                i.setStreakDays(b.streak());
                i.setTodayActions(b.todayActions());
                i.setInactiveDays(b.inactiveDays());
            }
        });
    }

    public OrgPatientListItem getOrgPatient(String orgId, String peopleId) {
        requireOrgWorkspaceAccess(orgId);
        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        if (profile == null) {
            throw new BusinessException(404, "患者不存在");
        }
        if (!requireTenantId().equals(profile.getTenantId())) {
            throw new BusinessException(403, "患者不属于当前租户");
        }
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(403, "患者未在本机构有效入组");
        }
        CareTeamMember teamMember = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        OrgPatientListItem item = toPatientItem(profile, membership, teamMember);
        item.setWatched(isWatched(orgId, peopleId));
        return item;
    }

    /** 将患者加入当前员工在本机构的重点关注（幂等）。 */
    @Transactional
    public OrgPatientListItem watchPatient(String orgId, String peopleId) {
        OrgPatientListItem item = getOrgPatient(orgId, peopleId);
        if (Boolean.TRUE.equals(item.getWatched())) {
            return item;
        }
        String staffId = requireStaffId();
        StaffPatientWatch row = new StaffPatientWatch();
        row.setTenantId(requireTenantId());
        row.setOrgId(orgId);
        row.setStaffId(staffId);
        row.setPeopleId(peopleId);
        EntityMeta.onCreate(row);
        staffPatientWatchMapper.insert(row);
        item.setWatched(true);
        return item;
    }

    /** 取消当前员工对本机构患者的重点关注（幂等）。 */
    @Transactional
    public OrgPatientListItem unwatchPatient(String orgId, String peopleId) {
        OrgPatientListItem item = getOrgPatient(orgId, peopleId);
        if (!Boolean.TRUE.equals(item.getWatched())) {
            return item;
        }
        LocalDateTime now = LocalDateTime.now();
        staffPatientWatchMapper.softDelete(requireStaffId(), orgId, peopleId, now, now);
        item.setWatched(false);
        return item;
    }

    /**
     * 从当前机构移除患者：仅解除机构会员关系（档案本身保留），本机构列表不再可见。
     *
     * <p>若患者在本机构健管组中，一并移出并过期相关待办。
     */
    @Transactional
    public void removeOrgPatient(String orgId, String peopleId, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        if (profile == null || !requireTenantId().equals(profile.getTenantId())) {
            throw new BusinessException(404, "患者不存在");
        }
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(404, "患者未在本机构有效入组");
        }

        CareTeamMember teamMember = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        if (teamMember != null) {
            EntityMeta.onSoftDelete(teamMember);
            careTeamMemberMapper.softDelete(
                    teamMember.getId(), teamMember.getGmtDeleted(), teamMember.getGmtModified());
            WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
            if (gen != null) {
                gen.onPatientLeftTeam(orgId, peopleId);
            }
        }

        LocalDateTime now = LocalDateTime.now();
        membershipMapper.markLeft(membership.getId(), now);

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.MEMBERSHIP_LEAVE.name(),
                "people_org_membership",
                String.valueOf(membership.getId()),
                peopleId,
                AuditDetails.of("orgId", orgId));
    }

    private Set<String> currentWatchPeopleIds(String orgId) {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getStaffId() == null) {
            return Set.of();
        }
        List<String> ids = staffPatientWatchMapper.listPeopleIdsByStaffOrg(ctx.getStaffId(), orgId);
        return ids == null || ids.isEmpty() ? Set.of() : new HashSet<>(ids);
    }

    private boolean isWatched(String orgId, String peopleId) {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getStaffId() == null) {
            return false;
        }
        return staffPatientWatchMapper.findActive(ctx.getStaffId(), orgId, peopleId) != null;
    }

    /**
     * 建档：姓名 + 性别 + 出生日期为必要信息，证件选填；联系电话须填（可标「暂无」）并注明归属。
     *
     * @param attachPeopleId 查重确认「就是此人」时传入，复用已有档案并入组本机构
     */
    @Transactional
    public OrgPatientListItem createArchive(
            String orgId,
            String name,
            String attachPeopleId,
            String identityType,
            String identityValue,
            String gender,
            LocalDate birthday,
            String mobile,
            String mobileOwner,
            boolean noMobile,
            String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        String tenantId = requireTenantId();
        String staffId = requireStaffId();
        name = PeopleNames.requireDisplayName(name);
        boolean noSelf = noMobile;
        String mobileNorm;
        String ownerNorm;
        if (noSelf) {
            mobileNorm = MobileNumbers.requireContact(mobile);
            ownerNorm = MobileOwnerEnum.require(mobileOwner);
            if (MobileOwnerEnum.SELF.name().equals(ownerNorm)) {
                throw new BusinessException(400, "无本人号时，请选择联系人归属");
            }
            if (attachPeopleId != null) {
                throw new BusinessException(400, "无本人号不能按号码关联已有档案");
            }
        } else {
            ownerNorm = MobileOwnerEnum.require(mobileOwner);
            if (!MobileOwnerEnum.SELF.name().equals(ownerNorm)) {
                throw new BusinessException(400, "建档请填写本人手机号");
            }
            mobileNorm = MobileNumbers.requireSelf(mobile);
            // 平台级对齐：手机号 + 姓名；命中则复用 people_id（可跨原租户）
            PeopleProfile byKey = peopleProfileMapper.findBySelfMobileAndName(mobileNorm, name);
            if (byKey != null) {
                if (attachPeopleId != null && !attachPeopleId.equals(byKey.getId())) {
                    throw new BusinessException(409, "该手机号+姓名已对应另一份档案，请确认后关联");
                }
                attachPeopleId = byKey.getId();
            } else if (attachPeopleId == null) {
                // 同号异名允许新建；同号下若调用方未指定 attach，不因「仅同号」自动绑错人
                List<PeopleProfile> sameMobile = peopleProfileMapper.listBySelfMobileGlobal(mobileNorm);
                if (sameMobile.size() == 1
                        && MobileNumbers.sameName(name, sameMobile.get(0).getDisplayName())) {
                    attachPeopleId = sameMobile.get(0).getId();
                }
            }
        }
        boolean hasIdentity = StringUtils.hasText(identityValue);
        PeopleProfile profile;
        boolean createdProfile = false;
        String resolvedType = null;
        String resolvedMask = null;

        if (attachPeopleId != null) {
            profile = peopleProfileMapper.findById(attachPeopleId);
            if (profile == null) {
                throw new BusinessException(404, "要关联的档案不存在");
            }
            if (hasIdentity) {
                IdentityPayload payload = resolveIdentity(tenantId, identityType, identityValue, gender, birthday);
                PeopleIdentity occupied =
                        peopleIdentityMapper.findByTenantTypeHash(tenantId, payload.type().name(), payload.hash());
                if (occupied != null && !occupied.getPeopleId().equals(profile.getId())) {
                    throw new BusinessException(409, "该证件已属于另一份档案，如为同一人请由租户管理员合并档案");
                }
                if (peopleIdentityMapper.findByPeopleAndType(profile.getId(), payload.type().name()) == null) {
                    insertIdentity(tenantId, profile.getId(), payload);
                }
                if (payload.gender() != null) {
                    profile.setGender(payload.gender());
                }
                if (payload.birthday() != null) {
                    profile.setBirthday(payload.birthday());
                }
                resolvedType = payload.type().name();
                resolvedMask = payload.mask();
            }
            fillBlankDemographics(profile, gender, birthday, mobileNorm, ownerNorm);
            EntityMeta.onUpdate(profile);
            peopleProfileMapper.updateProfile(profile);
        } else if (!hasIdentity) {
            if (!StringUtils.hasText(gender) || birthday == null) {
                throw new BusinessException(400, "请填写性别和出生日期");
            }
            profile = newPeople(tenantId, name.trim(), gender, birthday, mobileNorm, ownerNorm);
            createdProfile = true;
        } else {
            IdentityPayload payload = resolveIdentity(tenantId, identityType, identityValue, gender, birthday);
            PeopleIdentity existing =
                    peopleIdentityMapper.findByTenantTypeHash(tenantId, payload.type().name(), payload.hash());
            if (existing != null) {
                profile = peopleProfileMapper.findById(existing.getPeopleId());
                if (profile == null) {
                    throw new BusinessException(500, "证件数据异常，请联系管理员");
                }
                if (!noSelf
                        && StringUtils.hasText(profile.getMobile())
                        && MobileOwnerEnum.SELF.name().equals(profile.getMobileOwner())
                        && !mobileNorm.equals(profile.getMobile())) {
                    throw new BusinessException(409, "证件和手机号不是同一人，请联系租户管理员合并档案");
                }
                fillBlankDemographics(profile, payload.gender(), payload.birthday(), mobileNorm, ownerNorm);
                EntityMeta.onUpdate(profile);
                peopleProfileMapper.updateProfile(profile);
                resolvedType = existing.getIdentityType();
                resolvedMask = existing.getIdentityValueMask();
            } else {
                profile = newPeople(tenantId, name.trim(), payload.gender(), payload.birthday(), mobileNorm, ownerNorm);
                insertIdentity(tenantId, profile.getId(), payload);
                createdProfile = true;
                resolvedType = payload.type().name();
                resolvedMask = payload.mask();
            }
        }

        PatientOrgMembership membership = ensureMembership(orgId, tenantId, profile.getId(), staffId);
        ensureBasicArchive(tenantId, profile.getId(), staffId);
        ensureCareAssignment(orgId, tenantId, profile.getId());

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                tenantId,
                AuditActionEnum.PATIENT_ARCHIVE_CREATE.name(),
                "people_profile",
                String.valueOf(profile.getId()),
                profile.getId(),
                AuditDetails.of("orgId", orgId, "createdProfile", createdProfile));

        CareTeamMember tm = careTeamMemberMapper.findPeopleInOrg(orgId, profile.getId());
        OrgPatientListItem item = toPatientItem(profile, membership, tm);
        if (resolvedMask != null) {
            item.setIdentityMask(resolvedMask);
            item.setIdentityType(resolvedType);
        }
        return item;
    }

    /**
     * 建档前查重：平台级按本人手机号列出候选人；手机号+姓名一致可自动关联。
     *
     * @param inCurrentOrg 已在本机构入组，无需再建
     * @param confirmRequired 同号但姓名不同，需人工确认是否关联
     */
    public record DuplicateCandidate(
            String peopleId,
            String displayName,
            String gender,
            LocalDate birthday,
            String mobileMasked,
            String mobileOwner,
            boolean hasIdentity,
            boolean inCurrentOrg,
            boolean confirmRequired) {}

    public List<DuplicateCandidate> findPossibleDuplicates(
            String orgId, String name, String gender, LocalDate birthday, String mobile) {
        requireOrgWorkspaceAccess(orgId);
        String self = MobileNumbers.trySelf(mobile);
        if (self == null) {
            return List.of();
        }
        List<DuplicateCandidate> out = new ArrayList<>();
        for (PeopleProfile p : peopleProfileMapper.listBySelfMobileGlobal(self)) {
            PatientOrgMembership m = membershipMapper.findByOrgAndPeople(orgId, p.getId());
            boolean same = MobileNumbers.sameName(name, p.getDisplayName());
            out.add(new DuplicateCandidate(
                    p.getId(),
                    p.getDisplayName(),
                    p.getGender(),
                    p.getBirthday(),
                    maskMobile(p.getMobile()),
                    p.getMobileOwner(),
                    peopleIdentityMapper.findPrimaryMask(p.getId()) != null,
                    m != null && MembershipStatusEnum.ACTIVE.matches(m.getStatus()),
                    !same));
        }
        return out;
    }

    /** 已建档患者补充证件；证件属于另一份档案时提示合并，不自动处理。 */
    @Transactional
    public OrgPatientListItem addIdentity(
            String orgId, String peopleId, String identityType, String identityValue, String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        String tenantId = requireTenantId();
        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        if (profile == null || !tenantId.equals(profile.getTenantId())) {
            throw new BusinessException(404, "患者不存在");
        }
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(403, "患者未在本机构有效入组");
        }
        IdentityPayload payload =
                resolveIdentity(tenantId, identityType, identityValue, profile.getGender(), profile.getBirthday());
        if (peopleIdentityMapper.findByPeopleAndType(peopleId, payload.type().name()) != null) {
            throw new BusinessException(409, "该患者已登记过此类证件");
        }
        PeopleIdentity occupied =
                peopleIdentityMapper.findByTenantTypeHash(tenantId, payload.type().name(), payload.hash());
        if (occupied != null) {
            PeopleProfile other = peopleProfileMapper.findById(occupied.getPeopleId());
            String otherName = other == null ? "另一份档案" : "「" + other.getDisplayName() + "」";
            throw new BusinessException(409, "该证件已登记在" + otherName + "名下，如为同一人请联系租户管理员合并档案");
        }
        insertIdentity(tenantId, peopleId, payload);
        if (payload.type() == PeopleIdentityTypeEnum.ID_CARD) {
            profile.setGender(payload.gender());
            profile.setBirthday(payload.birthday());
            EntityMeta.onUpdate(profile);
            peopleProfileMapper.updateProfile(profile);
        }
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                tenantId,
                AuditActionEnum.PATIENT_IDENTITY_ADD.name(),
                "people_identity",
                peopleId,
                peopleId,
                AuditDetails.of("orgId", orgId, "identityType", payload.type().name()));
        CareTeamMember tm = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        return toPatientItem(profile, membership, tm);
    }

    private static String maskMobile(String mobile) {
        if (!StringUtils.hasText(mobile)) {
            return null;
        }
        String m = mobile.trim();
        return m.length() >= 7 ? m.substring(0, 3) + "****" + m.substring(m.length() - 4) : "****";
    }

    private OrgPatientListItem toPatientItem(
            PeopleProfile p, PatientOrgMembership m, CareTeamMember teamMember) {
        return toPatientItem(p, m, teamMember, true);
    }

    private OrgPatientListItem toPatientItem(
            PeopleProfile p, PatientOrgMembership m, CareTeamMember teamMember, boolean withTags) {
        PeopleIdentity id = peopleIdentityMapper.findPrimaryMask(p.getId());
        backfillDemographicsFromIdentity(p, id);
        OrgPatientListItem item = new OrgPatientListItem();
        item.setPeopleId(p.getId());
        item.setDisplayName(p.getDisplayName());
        item.setGender(p.getGender());
        item.setBirthday(p.getBirthday());
        item.setJoinedAt(m.getJoinedAt());
        if (id != null) {
            item.setIdentityMask(id.getIdentityValueMask());
            item.setIdentityType(id.getIdentityType());
        }
        CareTeam team = null;
        if (teamMember != null) {
            team = careTeamMapper.findById(teamMember.getTeamId());
            if (team != null) {
                item.setCareTeamId(team.getId());
                item.setCareTeamName(team.getName());
            }
        }
        int cardCount = accountPatientMapper.countByPeople(p.getId());
        item.setClientCardCount(cardCount);
        item.setClientLinked(cardCount > 0);
        item.setMobile(p.getMobile());
        item.setMobileOwner(p.getMobileOwner());
        item.setAddress(p.getAddress());
        item.setEducationLevel(p.getEducationLevel());
        item.setMaritalStatus(p.getMaritalStatus());
        item.setOccupation(p.getOccupation());
        enrichClinicalSummary(item, p.getTenantId(), m.getOrgId(), p.getId(), team, withTags);
        return item;
    }

    /** 病种 / 评估标签 / 主责健管师 / 档案完整度（列表展示用，失败不阻断）。 */
    private void enrichClinicalSummary(
            OrgPatientListItem item, String tenantId, String orgId, String peopleId, CareTeam team, boolean withTags) {
        try {
            List<String> labels = new ArrayList<>();
            for (DiseaseArchiveViewDto row : diseaseArchiveService.list(tenantId, peopleId)) {
                if (!StringUtils.hasText(row.getDiseaseCode())) {
                    continue;
                }
                String label = DiseaseCodeLabels.label(row.getDiseaseCode());
                if (StringUtils.hasText(label)) {
                    labels.add(label);
                }
            }
            item.setDiseaseLabels(labels);
        } catch (Exception ignored) {
            item.setDiseaseLabels(List.of());
        }

        if (withTags) {
            try {
                List<AssessmentTagView> tags = assessmentTagAssembler.assemble(tenantId, orgId, peopleId);
                item.setAssessmentTags(tags == null ? List.of() : tags);
            } catch (Exception ignored) {
                item.setAssessmentTags(List.of());
            }
        }

        try {
            // 主责以「当前所在健管组」为准；未入组不展示残留 assignment，避免未入组却显示主责
            String cmStaffId = null;
            if (team != null && StringUtils.hasText(team.getPrimaryCareManagerStaffId())) {
                cmStaffId = team.getPrimaryCareManagerStaffId();
            } else if (team != null) {
                PatientCareAssignment assignment = careAssignmentMapper.find(tenantId, peopleId);
                if (assignment != null && StringUtils.hasText(assignment.getPrimaryCareManagerStaffId())) {
                    cmStaffId = assignment.getPrimaryCareManagerStaffId();
                }
            }
            if (StringUtils.hasText(cmStaffId)) {
                item.setPrimaryCareManagerStaffId(cmStaffId);
                StaffProfile cm = staffProfileMapper.findById(cmStaffId);
                item.setPrimaryCareManagerName(cm == null ? null : cm.getDisplayName());
            }
        } catch (Exception ignored) {
            // ignore
        }

        try {
            ArchiveCompletenessDto c = archiveCompletenessService.compute(tenantId, peopleId);
            item.setArchiveCompletenessPercent(c.getPercent());
        } catch (Exception ignored) {
            item.setArchiveCompletenessPercent(null);
        }
    }

    /**
     * 更新患者人口学基础信息（姓名、性别、生日、联系方式、住址、文化程度、婚姻、职业）。
     */
    @Transactional
    public OrgPatientListItem updatePatientBasicInfo(
            String orgId,
            String peopleId,
            String displayName,
            String gender,
            LocalDate birthday,
            String mobile,
            String mobileOwner,
            String address,
            String educationLevel,
            String maritalStatus,
            String occupation,
            String actorAccountId) {
        requireOrgWorkspaceAccess(orgId);
        PeopleProfile profile = peopleProfileMapper.findById(peopleId);
        if (profile == null) {
            throw new BusinessException(404, "患者不存在");
        }
        if (!requireTenantId().equals(profile.getTenantId())) {
            throw new BusinessException(403, "患者不属于当前租户");
        }
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null || !MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            throw new BusinessException(403, "患者未在本机构有效入组");
        }
        String name = PeopleNames.requireDisplayName(displayName);
        String genderNorm = requireGenderCode(gender);
        LocalDate birthdayNorm = requireBirthday(birthday);
        String mobileNorm = normalizeBlank(mobile);
        if (mobileNorm != null) {
            if (mobileNorm.length() > 32) {
                throw new BusinessException(400, "联系方式过长");
            }
            if (!mobileNorm.matches("^[0-9+\\-\\s]{6,20}$")) {
                throw new BusinessException(400, "联系方式格式不正确");
            }
        }
        String addressNorm = normalizeBlank(address);
        if (addressNorm != null && addressNorm.length() > 256) {
            throw new BusinessException(400, "家庭住址过长");
        }
        String occupationNorm = normalizeBlank(occupation);
        if (occupationNorm != null && occupationNorm.length() > 64) {
            throw new BusinessException(400, "职业过长");
        }
        String educationNorm = normalizeBlank(educationLevel);
        if (educationNorm != null) {
            try {
                EducationLevelEnum.fromStored(educationNorm);
            } catch (IllegalArgumentException e) {
                throw new BusinessException(400, e.getMessage());
            }
        }
        String maritalNorm = normalizeBlank(maritalStatus);
        if (maritalNorm != null) {
            try {
                MaritalStatusEnum.fromStored(maritalNorm);
            } catch (IllegalArgumentException e) {
                throw new BusinessException(400, e.getMessage());
            }
        }

        profile.setDisplayName(name);
        profile.setNamePinyin(IdentityService.toPinyinKey(name));
        profile.setGender(genderNorm);
        profile.setBirthday(birthdayNorm);
        profile.setMobile(mobileNorm);
        profile.setMobileOwner(mobileNorm == null ? null : MobileOwnerEnum.normalize(mobileOwner));
        profile.setAddress(addressNorm);
        profile.setEducationLevel(educationNorm);
        profile.setMaritalStatus(maritalNorm);
        profile.setOccupation(occupationNorm);
        EntityMeta.onUpdate(profile);
        peopleProfileMapper.updateProfile(profile);
        accountPatientMapper.updateDisplayNameByPeopleId(peopleId, name, LocalDateTime.now());

        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                profile.getTenantId(),
                AuditActionEnum.PATIENT_BASIC_INFO_UPDATE.name(),
                "people_profile",
                profile.getId(),
                profile.getId(),
                AuditDetails.of("orgId", orgId, "displayName", name));

        CareTeamMember tm = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        return toPatientItem(profile, membership, tm);
    }

    private static String requireGenderCode(String gender) {
        String g = normalizeBlank(gender);
        if (g == null) {
            throw new BusinessException(400, "请选择性别");
        }
        String upper = g.toUpperCase(Locale.ROOT);
        if (!"MALE".equals(upper) && !"FEMALE".equals(upper) && !"UNKNOWN".equals(upper)) {
            throw new BusinessException(400, "性别不正确");
        }
        return upper;
    }

    private static LocalDate requireBirthday(LocalDate birthday) {
        if (birthday == null) {
            throw new BusinessException(400, "请选择出生日期");
        }
        LocalDate today = LocalDate.now();
        if (birthday.isAfter(today)) {
            throw new BusinessException(400, "出生日期不能晚于今天");
        }
        if (birthday.isBefore(LocalDate.of(1900, 1, 1))) {
            throw new BusinessException(400, "出生日期过早");
        }
        return birthday;
    }

    /** 历史档案缺的人口学信息 / 联系电话用本次填写补齐，不覆盖已有值。 */
    private static void fillBlankDemographics(
            PeopleProfile profile, String gender, LocalDate birthday, String mobile, String mobileOwner) {
        if (!StringUtils.hasText(profile.getGender()) && StringUtils.hasText(gender)) {
            profile.setGender(gender);
        }
        if (profile.getBirthday() == null && birthday != null) {
            profile.setBirthday(birthday);
        }
        if (!StringUtils.hasText(profile.getMobile()) && mobile != null) {
            profile.setMobile(mobile);
            profile.setMobileOwner(mobileOwner);
        }
    }

    /** 手机或座机；空返回 null。 */
    private static String normalizeMobile(String mobile) {
        String m = normalizeBlank(mobile);
        if (m == null) {
            return null;
        }
        if (m.length() > 32 || !m.matches("^[0-9+\\-\\s]{6,20}$")) {
            throw new BusinessException(400, "联系电话格式不正确");
        }
        return m;
    }

    private static String normalizeBlank(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    /**
     * 身份证建档后若 profile 缺生日/性别（历史数据或证件复用路径），从密文回填并落库。
     */
    private void backfillDemographicsFromIdentity(PeopleProfile profile, PeopleIdentity identity) {
        if (profile == null || identity == null) {
            return;
        }
        if (!PeopleIdentityTypeEnum.ID_CARD.name().equals(identity.getIdentityType())) {
            return;
        }
        boolean needGender = !StringUtils.hasText(profile.getGender());
        boolean needBirthday = profile.getBirthday() == null;
        if (!needGender && !needBirthday) {
            return;
        }
        if (!StringUtils.hasText(identity.getIdentityValueCipher())) {
            return;
        }
        try {
            String plain = idCardCrypto.decrypt(identity.getIdentityValueCipher());
            String idNo = plain;
            int sep = plain.indexOf('|');
            if (sep >= 0 && sep + 1 < plain.length()) {
                idNo = plain.substring(sep + 1);
            }
            if (!IdCardUtil.isValid(idNo)) {
                return;
            }
            if (needGender) {
                profile.setGender(IdCardUtil.parseGenderCode(idNo));
            }
            if (needBirthday) {
                profile.setBirthday(IdCardUtil.parseBirthday(idNo));
            }
            EntityMeta.onUpdate(profile);
            peopleProfileMapper.updateProfile(profile);
        } catch (Exception ignored) {
            // 解密失败不阻断列表/详情；年龄仍显示为 -
        }
    }

    private PeopleProfile newPeople(
            String tenantId, String name, String gender, LocalDate birthday, String mobile, String mobileOwner) {
        quotaService.assertAvailable(tenantId, QuotaKeyEnum.PATIENT_TOTAL, 1);
        PeopleProfile profile = new PeopleProfile();
        profile.setTenantId(tenantId);
        profile.setAccountId(null);
        profile.setDisplayName(name);
        profile.setGender(gender);
        profile.setBirthday(birthday);
        profile.setMobile(mobile);
        profile.setMobileOwner(mobileOwner);
        profile.setNamePinyin(IdentityService.toPinyinKey(name));
        profile.setAllergensJson("[]");
        EntityMeta.onCreate(profile);
        peopleProfileMapper.insert(profile);
        return profile;
    }

    private record IdentityPayload(
            PeopleIdentityTypeEnum type, String normalized, String hash, String cipher, String mask, String gender, LocalDate birthday) {
    }

    private IdentityPayload resolveIdentity(
            String tenantId, String identityType, String identityValue, String gender, LocalDate birthday) {
        if (!StringUtils.hasText(identityType) || !StringUtils.hasText(identityValue)) {
            throw new BusinessException(400, "请填写证件类型和证件号码");
        }
        PeopleIdentityTypeEnum type = PeopleIdentityTypeEnum.valueOf(identityType);
        String normalized = identityValue.trim().toUpperCase();
        String resolvedGender = gender;
        LocalDate resolvedBirthday = birthday;
        if (type == PeopleIdentityTypeEnum.ID_CARD) {
            normalized = IdCardUtil.normalize(identityValue);
            if (!IdCardUtil.isValid(normalized)) {
                throw new BusinessException(400, "身份证号无效");
            }
            resolvedGender = IdCardUtil.parseGenderCode(normalized);
            resolvedBirthday = IdCardUtil.parseBirthday(normalized);
        } else {
            if (!StringUtils.hasText(resolvedGender) || resolvedBirthday == null) {
                throw new BusinessException(400, "非身份证建档须填写性别和出生日期");
            }
            if (normalized.length() < 4) {
                throw new BusinessException(400, "证件号码过短");
            }
        }
        return new IdentityPayload(
                type,
                normalized,
                idCardCrypto.hash(tenantId, type.name() + "|" + normalized),
                idCardCrypto.encrypt(type.name() + "|" + normalized),
                IdCardUtil.mask(normalized),
                resolvedGender,
                resolvedBirthday);
    }

    private void insertIdentity(String tenantId, String peopleId, IdentityPayload payload) {
        PeopleIdentity identity = new PeopleIdentity();
        identity.setTenantId(tenantId);
        identity.setPeopleId(peopleId);
        identity.setIdentityType(payload.type().name());
        identity.setIdentityValueHash(payload.hash());
        identity.setIdentityValueCipher(payload.cipher());
        identity.setIdentityValueMask(payload.mask());
        EntityMeta.onCreate(identity);
        peopleIdentityMapper.insert(identity);
    }

    private PatientOrgMembership ensureMembership(String orgId, String tenantId, String peopleId, String staffId) {
        PatientOrgMembership membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
        if (membership == null) {
            membership = new PatientOrgMembership();
            membership.setTenantId(tenantId);
            membership.setOrgId(orgId);
            membership.setPeopleId(peopleId);
            membership.setStatus(MembershipStatusEnum.ACTIVE.name());
            membership.setInvitedByStaffId(staffId);
            EntityMeta.onCreate(membership);
            membership.setJoinedAt(membership.getGmtCreated());
            membershipMapper.insert(membership);
            FollowupScheduleService followups = followupScheduleService.getIfAvailable();
            if (followups != null) {
                // 先开入组/首诊；分配健管组等首诊办结后再开
                followups.ensureOnboardingOnJoin(tenantId, orgId, peopleId);
            }
        } else if (!MembershipStatusEnum.ACTIVE.matches(membership.getStatus())) {
            // 曾从本机构移除：建档四要素匹配后重新建立可见关系
            LocalDateTime now = LocalDateTime.now();
            membershipMapper.markActive(membership.getId(), now, staffId);
            membership.setStatus(MembershipStatusEnum.ACTIVE.name());
            membership.setLeftAt(null);
            membership.setJoinedAt(now);
            membership.setInvitedByStaffId(staffId);
            FollowupScheduleService followups = followupScheduleService.getIfAvailable();
            if (followups != null) {
                followups.ensureOnboardingOnJoin(tenantId, orgId, peopleId);
            }
        }
        return membership;
    }

    private void ensureBasicArchive(String tenantId, String peopleId, String staffId) {
        basicArchiveService.ensureEmpty(tenantId, peopleId, staffId);
    }

    private void ensureCareAssignment(String orgId, String tenantId, String peopleId) {
        PatientCareAssignment assignment = careAssignmentMapper.find(tenantId, peopleId);
        if (assignment == null) {
            assignment = new PatientCareAssignment();
            assignment.setTenantId(tenantId);
            assignment.setPeopleId(peopleId);
            assignment.setPrimaryOrgId(orgId);
            assignment.setPrimaryCareManagerStaffId(null);
            EntityMeta.onCreate(assignment);
            careAssignmentMapper.insert(assignment);
        }
    }

    private void syncCareAssignmentForTeamPatients(CareTeam team) {
        for (CareTeamMember member : careTeamMemberMapper.listByTeam(team.getId())) {
            if (!CareTeamMemberTypeEnum.PATIENT.matches(member.getMemberType())) {
                continue;
            }
            upsertCareAssignment(
                    team.getTenantId(),
                    member.getPeopleId(),
                    team.getOrgId(),
                    team.getPrimaryCareManagerStaffId());
        }
    }

    private void upsertCareAssignment(String tenantId, String patientId, String orgId, String careManagerStaffId) {
        PatientCareAssignment assignment = careAssignmentMapper.find(tenantId, patientId);
        if (assignment == null) {
            assignment = new PatientCareAssignment();
            assignment.setTenantId(tenantId);
            assignment.setPeopleId(patientId);
            assignment.setPrimaryOrgId(orgId);
            assignment.setPrimaryCareManagerStaffId(careManagerStaffId);
            EntityMeta.onCreate(assignment);
            careAssignmentMapper.insert(assignment);
        } else {
            assignment.setPrimaryOrgId(orgId);
            assignment.setPrimaryCareManagerStaffId(careManagerStaffId);
            EntityMeta.onUpdate(assignment);
            careAssignmentMapper.update(assignment);
        }
    }

    private void assertOrgClinicalStaff(String orgId, String staffId, StaffRoleEnum requiredRole) {
        String tenantId = requireTenantId();
        StaffProfile profile = staffProfileMapper.findById(staffId);
        if (profile == null || !tenantId.equals(profile.getTenantId())) {
            throw new BusinessException(400, "员工不属于当前租户：" + staffId);
        }
        Set<String> roles = staffRoleBindingMapper.listByStaff(staffId).stream()
                .map(StaffRoleBinding::getRoleCode)
                .collect(Collectors.toSet());
        boolean tenantAdmin = roles.contains(StaffRoleEnum.TENANT_ADMIN.name());
        if (!tenantAdmin && staffOrgBindingMapper.countBinding(staffId, orgId) <= 0) {
            throw new BusinessException(400, "员工未绑定该机构：" + staffId);
        }
        boolean clinical = roles.contains(StaffRoleEnum.CARE_MANAGER.name())
                || roles.contains(StaffRoleEnum.DOCTOR.name())
                || tenantAdmin;
        if (!clinical) {
            throw new BusinessException(400, "员工不是健管师或医生：" + staffId);
        }
        if (requiredRole != null && !roles.contains(requiredRole.name())) {
            // 租户管理员可兼任主责健管师，无需再挂 CARE_MANAGER
            if (requiredRole == StaffRoleEnum.CARE_MANAGER && tenantAdmin) {
                return;
            }
            throw new BusinessException(400, "员工缺少角色 " + requiredRole.name());
        }
    }

    private void ensureStaffMember(CareTeam team, String staffId) {
        CareTeamMember existing = careTeamMemberMapper.findStaff(team.getId(), staffId);
        if (existing != null) {
            return;
        }
        careTeamMemberMapper.insert(newStaffMember(team, staffId));
    }

    private CareTeamMember newStaffMember(CareTeam team, String staffId) {
        CareTeamMember member = new CareTeamMember();
        member.setTenantId(team.getTenantId());
        member.setOrgId(team.getOrgId());
        member.setTeamId(team.getId());
        member.setMemberType(CareTeamMemberTypeEnum.STAFF.name());
        member.setStaffId(staffId);
        EntityMeta.onCreate(member);
        member.setJoinedAt(member.getGmtCreated());
        return member;
    }

    private CareTeam requireTeamInOrg(String orgId, String teamId) {
        CareTeam team = careTeamMapper.findById(teamId);
        if (team == null || !orgId.equals(team.getOrgId())) {
            throw new BusinessException(404, "健管组不存在");
        }
        return team;
    }

    /** 同一机构下健管组名称不可重复（软删后可复用）。 */
    private void assertCareTeamNameUnique(String orgId, String name, String excludeTeamId) {
        CareTeam existing = careTeamMapper.findByOrgAndName(orgId, name);
        if (existing == null) {
            return;
        }
        if (StringUtils.hasText(excludeTeamId) && excludeTeamId.equals(existing.getId())) {
            return;
        }
        throw new BusinessException(400, "机构内已存在同名健管组，请换一个名称");
    }

    /** 非租户管理员只能把患者分到自己主责的健管组。 */
    private void assertCanAssignPatientToTeam(CareTeam target) {
        if (isTenantAdmin()) {
            return;
        }
        String staffId = requireStaffId();
        if (!staffId.equals(target.getPrimaryCareManagerStaffId())) {
            throw new BusinessException(403, "只能将患者分配到自己主责的健管组");
        }
    }

    private CareTeamListItem toTeamItem(CareTeam team) {
        CareTeamListItem item = new CareTeamListItem();
        item.setId(team.getId());
        item.setTeamCode(team.getTeamCode());
        item.setName(team.getName());
        item.setPrimaryCareManagerStaffId(team.getPrimaryCareManagerStaffId());
        item.setPrimaryDoctorStaffId(team.getPrimaryDoctorStaffId());
        item.setStatus(team.getStatus());
        item.setCreatedAt(team.getGmtCreated());
        item.setMemberCount(careTeamMemberMapper.countActiveByTeam(team.getId()));
        StaffProfile cm = staffProfileMapper.findById(team.getPrimaryCareManagerStaffId());
        if (cm != null) {
            item.setPrimaryCareManagerName(cm.getDisplayName());
        }
        if (team.getPrimaryDoctorStaffId() != null) {
            StaffProfile doc = staffProfileMapper.findById(team.getPrimaryDoctorStaffId());
            if (doc != null) {
                item.setPrimaryDoctorName(doc.getDisplayName());
            }
        }
        return item;
    }

    private Map<String, List<String>> loadRoles(List<String> staffIds) {
        Map<String, List<String>> map = new HashMap<>();
        if (staffIds.isEmpty()) {
            return map;
        }
        for (StaffRoleBinding binding : staffRoleBindingMapper.listByStaffIds(staffIds)) {
            map.computeIfAbsent(binding.getStaffId(), k -> new ArrayList<>()).add(binding.getRoleCode());
        }
        return map;
    }

    private void auditAddMember(String actorAccountId, String teamId, CareTeamMember member) {
        auditService.record(
                PortalEnum.B.code(),
                actorAccountId,
                "STAFF",
                requireTenantId(),
                AuditActionEnum.CARE_TEAM_MEMBER_ADD.name(),
                "care_team_member",
                String.valueOf(member.getId()),
                member.getPeopleId(),
                AuditDetails.of("teamId", teamId, "memberType", member.getMemberType()));
    }

    private static boolean isTenantAdmin() {
        return currentRoles().contains(StaffRoleEnum.TENANT_ADMIN.name());
    }

    private static Set<String> currentRoles() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getRoles() == null) {
            return Set.of();
        }
        return new HashSet<>(ctx.getRoles());
    }

    private static String requireTenantId() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getTenantId() == null) {
            throw new BusinessException(401, "缺少租户上下文");
        }
        return ctx.getTenantId();
    }

    private static String requireStaffId() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getStaffId() == null) {
            throw new BusinessException(401, "缺少员工上下文");
        }
        return ctx.getStaffId();
    }

    private static String blankToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
