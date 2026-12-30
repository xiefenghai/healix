package com.healix.core.cockpit.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.adherence.dto.AdherenceDayPointDto;
import com.healix.core.adherence.dto.AdherenceLifestyleMetricsDto;
import com.healix.core.adherence.dto.AdherencePatientDetailDto;
import com.healix.core.adherence.dto.AdherencePatientItemDto;
import com.healix.core.adherence.service.AdherenceQueryService;
import com.healix.core.allergy.enums.AllergyStatusEnum;
import com.healix.core.allergy.service.AllergyQueryService;
import com.healix.core.archive.dto.ArchiveCompletenessDto;
import com.healix.core.archive.dto.DiseaseArchiveViewDto;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.archive.service.ArchiveCompletenessService;
import com.healix.core.archive.service.DiseaseArchiveService;
import com.healix.core.assessment.dto.AssessmentTagView;
import com.healix.core.assessment.support.AssessmentTagAssembler;
import com.healix.core.care.domain.CareTeam;
import com.healix.core.care.domain.CareTeamMember;
import com.healix.core.care.mapper.CareTeamMapper;
import com.healix.core.care.mapper.CareTeamMemberMapper;
import com.healix.core.cockpit.dto.CockpitDraftInboxItemDto;
import com.healix.core.cockpit.dto.CockpitFocusDto;
import com.healix.core.cockpit.dto.CockpitMineTeamGroupDto;
import com.healix.core.cockpit.dto.CockpitPriorityCardDto;
import com.healix.core.cockpit.dto.CockpitSummaryDto;
import com.healix.core.identity.enums.StaffRoleEnum;
import com.healix.core.job.support.JobCronSupport;
import com.healix.core.observation.dto.MetricLatestSlotDto;
import com.healix.core.observation.service.MetricService;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import com.healix.core.people.domain.PeopleProfile;
import com.healix.core.people.mapper.PeopleProfileMapper;
import com.healix.core.people.support.DiseaseCodeLabels;
import com.healix.core.vitals.enums.MetricTypeEnum;
import com.healix.core.workspace.dto.OrgPatientListItem;
import com.healix.core.workspace.mapper.StaffPatientWatchMapper;
import com.healix.core.workspace.service.OrgWorkspaceService;
import com.healix.core.careplan.domain.CarePlan;
import com.healix.core.careplan.domain.CarePlanTask;
import com.healix.core.careplan.dto.CarePlanBundleDto;
import com.healix.core.careplan.enums.CarePlanCommResultEnum;
import com.healix.core.careplan.enums.CarePlanStatusEnum;
import com.healix.core.careplan.mapper.CarePlanMapper;
import com.healix.core.careplan.mapper.CarePlanTaskMapper;
import com.healix.core.careplan.service.CarePlanService;
import com.healix.core.water.support.WaterIntakeRules;
import com.healix.core.water.support.WaterTaskTargetResolver;
import com.healix.core.questionnaire.dto.IntakeStatusView;
import com.healix.core.questionnaire.service.QuestionnaireResponseService;
import com.healix.core.report.catalog.HealthReportPeriodType;
import com.healix.core.report.catalog.HealthReportStatus;
import com.healix.core.report.dto.HealthReportListItemDto;
import com.healix.core.report.service.HealthReportService;
import com.healix.core.worktask.catalog.WorkspaceTaskPriority;
import com.healix.core.worktask.catalog.WorkspaceTaskStatus;
import com.healix.core.worktask.catalog.WorkspaceTaskType;
import com.healix.core.worktask.domain.WorkspaceTask;
import com.healix.core.worktask.dto.WorkspaceTaskQuery;
import com.healix.core.reward.dto.RewardViews.CockpitWeek;
import com.healix.core.reward.service.RewardQueryService;
import com.healix.core.worktask.mapper.WorkspaceTaskMapper;
import com.healix.core.worktask.support.WorkspaceTaskLabels;
import com.healix.core.followup.catalog.FollowupType;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 智能驾驶舱感知层：汇总摘要、按人聚合今日优先、焦点患者快照。
 *
 * <p>左栏「立即处理 / 我的」只看当前员工名下（assignee）的 OPEN 任务；
 * 「待入组」看公海首诊与待分配健管组，引导先了解患者再分人。
 */
@Service
@RequiredArgsConstructor
public class CockpitService {

    private static final int TASK_FETCH = 100;
    private static final String PATIENT_REQUEST_LABEL = "申请回访";
    private static final int BP_HIGH_SYS = 140;
    private static final int BP_HIGH_DIA = 90;

    private final OrgWorkspaceService orgWorkspaceService;
    private final AdherenceQueryService adherenceQueryService;
    private final WorkspaceTaskMapper workspaceTaskMapper;
    private final PeopleProfileMapper peopleProfileMapper;
    private final CareTeamMemberMapper careTeamMemberMapper;
    private final CareTeamMapper careTeamMapper;
    private final ArchiveAccessService archiveAccessService;
    private final DiseaseArchiveService diseaseArchiveService;
    private final ArchiveCompletenessService archiveCompletenessService;
    private final AssessmentTagAssembler assessmentTagAssembler;
    private final MetricService metricService;
    private final CarePlanService carePlanService;
    private final CarePlanMapper carePlanMapper;
    private final CarePlanTaskMapper carePlanTaskMapper;
    private final HealthReportService healthReportService;
    private final QuestionnaireResponseService questionnaireResponseService;
    private final StaffPatientWatchMapper staffPatientWatchMapper;
    private final PatientOrgMembershipMapper membershipMapper;
    private final ObjectProvider<RewardQueryService> rewardQueryService;
    private final AllergyQueryService allergyQueryService;

    /** 标准服务路径：建档→分组→首诊评估→制定方案→日常跟进→定期报告→阶段总结→结束 */
    private static final String[] SERVICE_STAGE_CODES = {
        "ARCHIVE",
        "TEAM_ASSIGN",
        "INTAKE",
        "CARE_PLAN",
        "FOLLOWUP",
        "PERIODIC_REPORT",
        "STAGE_SUMMARY",
        "ENDED"
    };
    private static final String[] SERVICE_STAGE_LABELS = {
        "建档", "分组", "首诊评估", "制定方案", "日常跟进", "定期报告", "阶段总结", "结束"
    };

    public CockpitSummaryDto summary(String tenantId, String orgId) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        String staffId = requireStaffId();

        CockpitSummaryDto dto = new CockpitSummaryDto();
        // 顶栏「待办」：只计挂在我身上的 OPEN 任务条数
        long mineOpen = workspaceTaskMapper.countOpenMine(orgId, staffId);
        dto.setOpenTaskCount((int) mineOpen);
        dto.setRedCount(0);

        List<CockpitPriorityCardDto> all = buildPriorityCards(tenantId, orgId, staffId);
        int overdue = 0;
        int urgent = 0;
        int mine = 0;
        for (CockpitPriorityCardDto card : all) {
            overdue += Math.max(0, card.getOverdueTaskCount());
            if (matchTab("urgent", card)) {
                urgent++;
            }
            if (matchTab("mine", card)) {
                mine++;
            }
        }
        int pendingPlan = 0;
        int pendingReport = 0;
        for (WorkspaceTask t : loadMineOpenTasks(tenantId, orgId, staffId)) {
            if (t == null || !StringUtils.hasText(t.getTaskType())) {
                continue;
            }
            if (WorkspaceTaskType.PLAN_CREATE.matches(t.getTaskType())
                    || WorkspaceTaskType.PLAN_REVIEW.matches(t.getTaskType())) {
                pendingPlan++;
            } else if (WorkspaceTaskType.REPORT_REVIEW.matches(t.getTaskType())) {
                pendingReport++;
            }
        }
        dto.setOverdueCount(overdue);
        dto.setUrgentCount(urgent);
        // 「我的关注」= 个人重点关注人数，与任务分桶无关
        dto.setWatchCount(staffPatientWatchMapper.countByStaffOrg(staffId, orgId));
        dto.setMineCount(mine);
        // 待入组 Tab 已下线；字段保留兼容旧前端，恒为 0
        dto.setIntakeCount(0);
        List<OrgPatientListItem> unassigned =
                orgWorkspaceService.listOrgPatients(orgId, null, null, true);
        dto.setUnassignedPatientCount(unassigned == null ? 0 : unassigned.size());
        dto.setOrgPatientCount(membershipMapper.countActiveByOrg(orgId));
        List<CareTeam> myPrimaryTeams = careTeamMapper.listByPrimaryCareManager(orgId, staffId);
        dto.setPrimaryCareTeamCount(myPrimaryTeams == null ? 0 : myPrimaryTeams.size());
        dto.setPendingCarePlanDraftCount(pendingPlan);
        dto.setPendingReportDraftCount(pendingReport);
        RewardQueryService rewards = rewardQueryService.getIfAvailable();
        if (rewards != null) {
            CockpitWeek week = rewards.cockpitWeek(tenantId, orgId);
            dto.setRewardWeekPoints(week.weekPoints());
            dto.setRewardFullDayCount(week.fullDayCount());
            dto.setRewardActiveTodayCount(week.activeTodayCount());
        }
        return dto;
    }

    /**
     * 左栏优先患者。
     *
     * @param tab urgent = 我的高优在办；watch = 个人重点关注；mine = 我的全部在办；默认 urgent。
     *     历史值 {@code intake}（待入组）已下线，归一为 urgent——有真实待办的人仍会出现在立即处理。
     */
    public List<CockpitPriorityCardDto> priority(String tenantId, String orgId, String tab) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        String staffId = requireStaffId();
        String bucket = normalizeTab(tab);
        if ("watch".equals(bucket)) {
            return buildWatchedCards(orgId, staffId);
        }
        return buildPriorityCards(tenantId, orgId, staffId).stream()
                .filter(c -> matchTab(bucket, c))
                .toList();
    }

    /**
     * 我的患者：当前员工作为主责健管师的健管组下全部患者（可按姓名关键字筛选）。
     * 卡片字段与「立即处理 / 我的关注」对齐；无待办也可列出，供驾驶舱注入对话。
     */
    public List<CockpitPriorityCardDto> myPatients(String orgId, String keyword) {
        List<CockpitPriorityCardDto> out = new ArrayList<>();
        for (CockpitMineTeamGroupDto g : myPatientGroups(orgId, keyword)) {
            if (g.getPatients() != null) {
                out.addAll(g.getPatients());
            }
        }
        return out;
    }

    /**
     * 「我的患者」按主责健管组分组；无患者的组也返回（搜索关键字时仅保留有命中的组）。
     * 顶部固定前置「未分组患者」虚拟组（机构内尚未入组的档案），避免建档后「凭空消失」。
     */
    public List<CockpitMineTeamGroupDto> myPatientGroups(String orgId, String keyword) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        String staffId = requireStaffId();
        List<CareTeam> teams = careTeamMapper.listByPrimaryCareManager(orgId, staffId);
        if (teams == null) {
            teams = List.of();
        }
        boolean filtering = StringUtils.hasText(keyword);

        List<CockpitMineTeamGroupDto> out = new ArrayList<>();

        // 未入组档案：始终置于列表顶部（有命中才展示；搜索无命中则跳过）
        List<OrgPatientListItem> unassignedRows =
                orgWorkspaceService.listOrgPatients(orgId, keyword, null, true);
        List<CockpitPriorityCardDto> unassignedCards =
                buildPatientRosterCards(
                        orgId,
                        staffId,
                        unassignedRows == null ? List.of() : unassignedRows,
                        "mine",
                        "待分配健管组",
                        "TEAM_ASSIGN");
        if (!unassignedCards.isEmpty()) {
            for (CockpitPriorityCardDto card : unassignedCards) {
                if (card == null) {
                    continue;
                }
                card.setCareTeamId(null);
                card.setCareTeamName(null);
                if (!StringUtils.hasText(card.getTopReason())
                        || "主责患者".equals(card.getTopReason())
                        || "今日关注".equals(card.getTopReason())) {
                    card.setTopReason("待分配健管组");
                }
            }
            CockpitMineTeamGroupDto ua = new CockpitMineTeamGroupDto();
            ua.setCareTeamId(CockpitMineTeamGroupDto.UNASSIGNED_GROUP_ID);
            ua.setCareTeamName("未分组患者");
            ua.setPatients(new ArrayList<>(unassignedCards));
            out.add(ua);
        }

        if (teams.isEmpty()) {
            return out;
        }

        Map<String, OrgPatientListItem> byPeople = new java.util.LinkedHashMap<>();
        for (CareTeam team : teams) {
            List<OrgPatientListItem> rows =
                    orgWorkspaceService.listOrgPatients(orgId, keyword, team.getId(), null);
            if (rows == null) {
                continue;
            }
            for (OrgPatientListItem row : rows) {
                if (row == null || !StringUtils.hasText(row.getPeopleId())) {
                    continue;
                }
                byPeople.putIfAbsent(row.getPeopleId(), row);
            }
        }
        List<CockpitPriorityCardDto> cards =
                buildPatientRosterCards(
                        orgId, staffId, new ArrayList<>(byPeople.values()), "mine", "主责患者", null);
        Map<String, List<CockpitPriorityCardDto>> cardsByTeam = new HashMap<>();
        for (CockpitPriorityCardDto card : cards) {
            if (card == null || !StringUtils.hasText(card.getCareTeamId())) {
                continue;
            }
            cardsByTeam
                    .computeIfAbsent(card.getCareTeamId(), k -> new ArrayList<>())
                    .add(card);
        }
        for (CareTeam team : teams) {
            if (team == null || !StringUtils.hasText(team.getId())) {
                continue;
            }
            List<CockpitPriorityCardDto> teamCards =
                    cardsByTeam.getOrDefault(team.getId(), List.of());
            if (filtering && teamCards.isEmpty()) {
                continue;
            }
            CockpitMineTeamGroupDto g = new CockpitMineTeamGroupDto();
            g.setCareTeamId(team.getId());
            g.setCareTeamName(StringUtils.hasText(team.getName()) ? team.getName() : "未命名组");
            g.setPatients(new ArrayList<>(teamCards));
            out.add(g);
        }
        return out;
    }

    /** 个人重点关注患者卡片（可无待办）。 */
    private List<CockpitPriorityCardDto> buildWatchedCards(String orgId, String staffId) {
        List<OrgPatientListItem> watched =
                orgWorkspaceService.listOrgPatients(orgId, null, null, null, true);
        return buildPatientRosterCards(orgId, staffId, watched, "watch", "重点关注", "WATCHED");
    }

    /**
     * 将机构患者列表叠上名下 OPEN 任务，产出与优先卡同结构的左栏卡片。
     *
     * @param extraBadge 额外徽章（如 WATCHED）；可为 null
     * @param defaultReason 无任务时的兜底说明
     */
    private List<CockpitPriorityCardDto> buildPatientRosterCards(
            String orgId,
            String staffId,
            List<OrgPatientListItem> patients,
            String bucket,
            String defaultReason,
            String extraBadge) {
        if (patients == null || patients.isEmpty()) {
            return List.of();
        }
        Map<String, CockpitPriorityCardDto> taskByPeople = new HashMap<>();
        for (CockpitPriorityCardDto card : buildPriorityCards(requireTenantId(), orgId, staffId)) {
            taskByPeople.put(card.getPeopleId(), card);
        }
        List<CockpitPriorityCardDto> out = new ArrayList<>();
        for (OrgPatientListItem p : patients) {
            if (p == null || !StringUtils.hasText(p.getPeopleId())) {
                continue;
            }
            CockpitPriorityCardDto fromTask = taskByPeople.get(p.getPeopleId());
            CockpitPriorityCardDto card;
            if (fromTask != null) {
                card = fromTask;
                if (!StringUtils.hasText(card.getCareTeamName()) && StringUtils.hasText(p.getCareTeamName())) {
                    card.setCareTeamId(p.getCareTeamId());
                    card.setCareTeamName(p.getCareTeamName());
                }
                if (card.getClientLinked() == null) {
                    card.setClientLinked(p.getClientLinked());
                }
            } else {
                card = ensureCard(new HashMap<>(), p.getPeopleId(), p.getDisplayName());
                card.setDisplayName(p.getDisplayName());
                card.setGender(p.getGender());
                fillProfile(card);
                fillCardDiseases(card, requireTenantId());
                card.setCareTeamId(p.getCareTeamId());
                card.setCareTeamName(p.getCareTeamName());
                card.setClientLinked(p.getClientLinked());
                card.setOpenTaskCount(0);
                card.setOverdueTaskCount(0);
                card.setUrgencyScore(0);
            }
            if (StringUtils.hasText(extraBadge)) {
                addBadge(card, extraBadge);
            }
            card.setBucket(bucket);
            if (!StringUtils.hasText(card.getTopReason()) || "今日关注".equals(card.getTopReason())) {
                if (StringUtils.hasText(defaultReason)) {
                    card.setTopReason(defaultReason);
                } else if (StringUtils.hasText(p.getCareTeamName())) {
                    card.setTopReason(p.getCareTeamName());
                }
            }
            out.add(card);
        }
        enrichRosterPlanHints(requireTenantId(), orgId, out);
        // 「我的患者」按健管组聚拢，组内再按紧急度；其它名单仍全局按紧急度
        if ("mine".equals(bucket)) {
            out.sort(Comparator.comparing(
                            (CockpitPriorityCardDto c) ->
                                    c.getCareTeamName() == null || c.getCareTeamName().isBlank()
                                            ? "\uFFFF"
                                            : c.getCareTeamName())
                    .thenComparing(
                            (CockpitPriorityCardDto c) ->
                                    c.getCareTeamId() == null ? "" : c.getCareTeamId())
                    .thenComparing(
                            Comparator.comparingInt(CockpitPriorityCardDto::getUrgencyScore).reversed())
                    .thenComparing(c -> c.getDisplayName() == null ? "" : c.getDisplayName()));
        } else {
            out.sort(Comparator.comparingInt(CockpitPriorityCardDto::getUrgencyScore)
                    .reversed()
                    .thenComparing(c -> c.getDisplayName() == null ? "" : c.getDisplayName()));
        }
        return out;
    }

    private static String requireTenantId() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getTenantId() == null) {
            throw new BusinessException(401, "缺少租户上下文");
        }
        return ctx.getTenantId();
    }

    /**
     * 左栏花名册叠方案阶段线索。
     *
     * <p>不能只靠依从性宇宙（仅 ACTIVE 且窗口内才入列），否则「有草稿 / 审核中 / 沟通中 /
     * 客户退回」的患者会掉进前端兜底「待评估 / 未评估」。
     */
    private void enrichRosterPlanHints(String tenantId, String orgId, List<CockpitPriorityCardDto> cards) {
        if (cards == null || cards.isEmpty()) {
            return;
        }
        List<String> peopleIds = new ArrayList<>();
        for (CockpitPriorityCardDto card : cards) {
            if (card != null && StringUtils.hasText(card.getPeopleId())) {
                peopleIds.add(card.getPeopleId());
            }
        }
        if (peopleIds.isEmpty()) {
            return;
        }

        Map<String, AdherencePatientItemDto> adherenceByPeople = new HashMap<>();
        try {
            for (AdherencePatientItemDto item :
                    adherenceQueryService.listUniverse(
                            tenantId, orgId, LocalDate.now(JobCronSupport.ZONE))) {
                if (item != null && StringUtils.hasText(item.getPeopleId())) {
                    adherenceByPeople.put(item.getPeopleId(), item);
                }
            }
        } catch (Exception ignored) {
            // 依从率可缺，不影响方案阶段角标
        }

        Map<String, CarePlan> planByPeople = new HashMap<>();
        try {
            for (CarePlan plan : carePlanMapper.listByTenantAndPeopleIds(tenantId, peopleIds)) {
                if (plan != null && StringUtils.hasText(plan.getPeopleId())) {
                    planByPeople.put(plan.getPeopleId(), plan);
                }
            }
        } catch (Exception ignored) {
            // 方案态 enrichment 失败不影响左栏主流程
            return;
        }

        for (CockpitPriorityCardDto card : cards) {
            if (card == null || !StringUtils.hasText(card.getPeopleId())) {
                continue;
            }
            AdherencePatientItemDto item = adherenceByPeople.get(card.getPeopleId());
            if (item != null) {
                if (!StringUtils.hasText(card.getRiskLevel()) && StringUtils.hasText(item.getRiskLevel())) {
                    card.setRiskLevel(item.getRiskLevel());
                }
                if (item.getPlan() != null && card.getPlanRate7d() == null) {
                    card.setPlanRate7d(item.getPlan().getRate7d());
                }
            }

            CarePlan plan = planByPeople.get(card.getPeopleId());
            if (plan == null || !StringUtils.hasText(plan.getStatus())) {
                continue;
            }
            String st = plan.getStatus().trim().toUpperCase(Locale.ROOT);
            String reasonHint = null;
            if (CarePlanStatusEnum.ACTIVE.name().equals(st)) {
                addBadge(card, "PLAN_ACTIVE");
                reasonHint = "日常跟进";
            } else if (CarePlanStatusEnum.REVIEWED.name().equals(st)
                    || CarePlanStatusEnum.COMMUNICATING.name().equals(st)) {
                addBadge(card, "PLAN_IN_PROGRESS");
                reasonHint = CarePlanStatusEnum.COMMUNICATING.name().equals(st) ? "方案沟通中" : "方案待确认";
            } else if (CarePlanStatusEnum.DRAFT.name().equals(st)) {
                addBadge(card, "PLAN_DRAFT");
                String last = plan.getLastCommResult() == null ? "" : plan.getLastCommResult().trim().toUpperCase(Locale.ROOT);
                if (CarePlanCommResultEnum.NEED_REGENERATE.name().equals(last)) {
                    reasonHint = "客户退回·需重做";
                } else if (CarePlanCommResultEnum.NEED_MODIFY.name().equals(last)) {
                    reasonHint = "客户退回·需微调";
                } else {
                    reasonHint = "方案草稿";
                }
            } else {
                continue;
            }
            if (StringUtils.hasText(reasonHint)
                    && (!StringUtils.hasText(card.getTopReason())
                            || "主责患者".equals(card.getTopReason())
                            || "今日关注".equals(card.getTopReason())
                            || (card.getCareTeamName() != null
                                    && card.getCareTeamName().equals(card.getTopReason())))) {
                card.setTopReason(reasonHint);
            }
        }
    }

    /** 构建全量优先卡（未按 tab 过滤），供 summary / priority / topUrgent 共用。 */
    private List<CockpitPriorityCardDto> buildPriorityCards(String tenantId, String orgId, String staffId) {
        Map<String, CockpitPriorityCardDto> byPeople = new HashMap<>();
        for (WorkspaceTask task : loadMineOpenTasks(tenantId, orgId, staffId)) {
            CockpitPriorityCardDto card = ensureCard(byPeople, task.getPeopleId(), null);
            if (!StringUtils.hasText(card.getDisplayName())) {
                PeopleProfile p = peopleProfileMapper.findById(task.getPeopleId());
                card.setDisplayName(p == null ? task.getPeopleId() : p.getDisplayName());
            }
            fillProfile(card);
            fillTeamIfMissing(card, orgId, task.getPeopleId());
            card.getTaskIds().add(task.getId());
            WorkspaceTaskType type = WorkspaceTaskType.require(task.getTaskType());
            addBadge(card, type.name());
            if (WorkspaceTaskLabels.isPatientIntakeReview(task.getPayloadJson())) {
                addBadge(card, "INTAKE_REVIEW");
            }
            String label = taskLabel(task, type);
            if ("PATIENT_REQUEST".equals(task.getSource())) {
                addTaskType(card, type, PATIENT_REQUEST_LABEL);
            }
            addTaskType(card, type, label);
            if (StringUtils.hasText(task.getSummary()) && !label.equals(task.getSummary().trim())) {
                card.getReasonDetails().add(label + "：" + task.getSummary().trim());
            } else {
                card.getReasonDetails().add(label);
            }
            touchLatestTaskAt(card, task.getOpenedAt());
            bumpMaxPriority(card, effectivePriority(task, type));
            addBadge(card, "MINE");
            if (isOverdue(task)) {
                addBadge(card, "OVERDUE");
                card.setOverdueTaskCount(card.getOverdueTaskCount() + 1);
                if (task.getDueAt() != null) {
                    LocalDateTime due = task.getDueAt();
                    if (card.getEarliestOverdueAt() == null || due.isBefore(card.getEarliestOverdueAt())) {
                        card.setEarliestOverdueAt(due);
                    }
                    if (WorkspaceTaskLabels.isOnboardingFollowUp(type, task.getPayloadJson())
                            && (card.getEarliestOverdueDueAt() == null
                                    || due.isBefore(card.getEarliestOverdueDueAt()))) {
                        card.setEarliestOverdueDueAt(due);
                    }
                }
            }
            if ("PATIENT_REQUEST".equals(task.getSource())) {
                addBadge(card, "PATIENT_REQUEST");
            }
            rememberFocus(card, task, type, label);
        }

        List<CockpitPriorityCardDto> all = new ArrayList<>();
        for (CockpitPriorityCardDto card : byPeople.values()) {
            fillProfile(card);
            int open = card.getTaskIds() == null ? 0 : card.getTaskIds().size();
            if (open <= 0) {
                continue;
            }
            fillCardDiseases(card, tenantId);
            card.setOpenTaskCount(open);
            if (!StringUtils.hasText(card.getMaxTaskPriority())) {
                card.setMaxTaskPriority(WorkspaceTaskPriority.LOW.name());
            }
            card.setUrgencyScore(packUrgencyScore(card));
            card.setTopReason(topReason(card));
            card.setBucket(classifyBucket(card));
            all.add(card);
        }
        // 三维排序：超期数 → 最高任务优先级 → OPEN 待办数
        all.sort(Comparator.comparingInt(CockpitPriorityCardDto::getUrgencyScore)
                .reversed()
                .thenComparing(c -> c.getDisplayName() == null ? "" : c.getDisplayName()));
        return all;
    }

    public CockpitFocusDto focus(String tenantId, String orgId, String peopleId) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        archiveAccessService.assertStaffCanAccessPeople(tenantId, orgId, peopleId);
        var patient = orgWorkspaceService.getOrgPatient(orgId, peopleId);
        AdherencePatientDetailDto detail = adherenceQueryService.patientDetail(tenantId, orgId, peopleId, null, 7);

        CockpitFocusDto dto = new CockpitFocusDto();
        dto.setPeopleId(peopleId);
        dto.setDisplayName(patient.getDisplayName());
        dto.setGender(patient.getGender());
        if (patient.getBirthday() != null) {
            dto.setBirthday(patient.getBirthday().toString());
        }
        dto.setCareTeamId(patient.getCareTeamId());
        dto.setCareTeamName(patient.getCareTeamName());
        dto.setNeedsCareTeamAssign(!StringUtils.hasText(patient.getCareTeamId()));
        dto.setClientLinked(patient.getClientLinked());
        dto.setRiskLevel(detail.getRiskLevel());
        if (detail.getPlan() != null) {
            dto.setStreakDays(detail.getPlan().getStreakDays());
            dto.setPlanRate7d(detail.getPlan().getRate7d());
            dto.setPlanIncomplete(detail.getPlan().isTodayIncomplete());
        }
        if (detail.getMed() != null) {
            dto.setMedIncomplete(detail.getMed().isTodayIncomplete());
            dto.setMedDueDoseCount(detail.getMed().getDueDoseCount());
            dto.setMedTakenDoseCount(detail.getMed().getTakenDoseCount());
        }
        fillMedWindow(dto, detail);
        fillLifestyle(dto, tenantId, peopleId);
        dto.setAllergyText(resolveAllergyText(tenantId, peopleId));
        dto.setArchivePath("/workspace/patients/" + peopleId + "/archive");
        dto.setCareChatPath("/workspace/care-chat/" + peopleId);
        fillDiseases(dto, tenantId, peopleId);
        BloodPressure bp = resolveBloodPressure(tenantId, orgId, peopleId);
        if (bp != null) {
            dto.setBloodPressure(bp.text());
            dto.setBloodPressureAt(bp.recordedAt());
            dto.setBloodPressureHigh(bp.high());
        }
        fillArchiveCompleteness(dto, tenantId, peopleId);
        fillAssessmentTags(dto, tenantId, orgId, peopleId);

        String staffId = requireStaffId();
        List<String> exclude = doctorPublicExclude();
        for (WorkspaceTask task : loadVisibleOpenTasks(tenantId, orgId, staffId, exclude)) {
            if (!peopleId.equals(task.getPeopleId())) {
                continue;
            }
            CockpitFocusDto.OpenTaskBrief brief = new CockpitFocusDto.OpenTaskBrief();
            brief.setId(task.getId());
            WorkspaceTaskType type = WorkspaceTaskType.require(task.getTaskType());
            brief.setTaskType(type.name());
            brief.setTaskTypeLabel(type.label());
            brief.setSummary(task.getSummary());
            brief.setPriority(task.getPriority());
            brief.setOverdue(isOverdue(task));
            brief.setDueAt(task.getDueAt());
            brief.setTaskTypeLabel(taskLabel(task, type));
            if (type == WorkspaceTaskType.FOLLOW_UP) {
                String ft = WorkspaceTaskLabels.followupTypeFromPayload(task.getPayloadJson());
                if (StringUtils.hasText(ft)) {
                    brief.setFollowupType(ft);
                }
            }
            dto.getOpenTasks().add(brief);
        }
        fillPendingDrafts(dto, tenantId, orgId, peopleId);
        fillServiceStages(dto, tenantId, orgId, peopleId);
        fillWaterTargetMl(dto, tenantId, peopleId);
        return dto;
    }

    /** 从现行生效方案任务读取饮水目标，供助手/右栏与 PDF 方案对齐。 */
    private void fillWaterTargetMl(CockpitFocusDto dto, String tenantId, String peopleId) {
        try {
            List<CarePlanTask> tasks = carePlanTaskMapper.listActiveByPeople(tenantId, peopleId);
            if (tasks == null || tasks.isEmpty()) {
                return;
            }
            for (CarePlanTask task : tasks) {
                if (task == null) {
                    continue;
                }
                if (!WaterIntakeRules.looksLikeWaterTask(task.getCategory(), task.getTitle(), task.getTaskCode())) {
                    continue;
                }
                Integer ml = WaterTaskTargetResolver.targetMlOf(task);
                if (ml != null && ml > 0) {
                    dto.setWaterTargetMl(ml);
                    return;
                }
            }
        } catch (Exception ignored) {
            // 焦点快照不因饮水目标失败中断
        }
    }

    /**
     * 标准服务路径：建档→分组→首诊评估→制定方案→日常跟进→定期报告→阶段总结→结束。
     * current = 第一个未完成环节；出过定期报告才把「日常跟进」视为告一段落。
     * 已服务后被移出健管组：分组节点标 broken，并带回历史完成时间。
     */
    private void fillServiceStages(CockpitFocusDto dto, String tenantId, String orgId, String peopleId) {
        boolean teamDone = StringUtils.hasText(dto.getCareTeamId());
        LocalDateTime[] completedAt = new LocalDateTime[SERVICE_STAGE_CODES.length];

        // 建档：机构入组成员时间
        try {
            var membership = membershipMapper.findByOrgAndPeople(orgId, peopleId);
            if (membership != null) {
                completedAt[0] = membership.getJoinedAt() != null
                        ? membership.getJoinedAt()
                        : membership.getGmtCreated();
            }
        } catch (Exception ignored) {
            // ignore
        }
        if (completedAt[0] == null) {
            completedAt[0] = LocalDateTime.now(JobCronSupport.ZONE);
        }

        // 分组：最近一次入组（含已软删，用于移出后仍能展示完成时间）
        CareTeamMember latestTeamMember = null;
        try {
            latestTeamMember = careTeamMemberMapper.findLatestPeopleInOrgIncludingDeleted(orgId, peopleId);
            if (latestTeamMember != null) {
                completedAt[1] = latestTeamMember.getJoinedAt() != null
                        ? latestTeamMember.getJoinedAt()
                        : latestTeamMember.getGmtCreated();
            }
        } catch (Exception ignored) {
            // ignore
        }

        boolean openOnboarding = false;
        for (CockpitFocusDto.OpenTaskBrief t : dto.getOpenTasks()) {
            if (t == null) {
                continue;
            }
            if (WorkspaceTaskType.FOLLOW_UP.matches(t.getTaskType())
                    && FollowupType.ONBOARDING.name().equalsIgnoreCase(
                            t.getFollowupType() == null ? "" : t.getFollowupType())) {
                openOnboarding = true;
                break;
            }
        }

        boolean intakeDone = false;
        boolean intakeAwaitingStaffConfirm = false;
        LocalDateTime intakeAt = null;
        try {
            IntakeStatusView intake = questionnaireResponseService.intakeStatus(tenantId, peopleId);
            if (intake != null) {
                intakeAwaitingStaffConfirm = intake.isAwaitingStaffConfirm();
                // 患者初步交卷不算办结；须健管师确认后才推进 SOP
                intakeDone = intake.isHasSubmitted() && !intakeAwaitingStaffConfirm;
                dto.setIntakeSubmitted(intake.isHasSubmitted());
                dto.setIntakeAwaitingStaffConfirm(intakeAwaitingStaffConfirm);
                dto.setIntakeCompletenessPercent(intake.getCompletenessPercent());
                dto.setIntakeFilledCount(intake.getFilledCount());
                dto.setIntakeTotalCount(intake.getTotalCount());
                intakeAt = parseFlexibleDateTime(intake.getSubmittedAt());
            }
        } catch (Exception ignored) {
            // 焦点快照不因首诊状态失败中断
        }
        // 任务侧也标了待确认时，强制停在首诊（兼容旧卷尚无 confirmState）
        if (!intakeAwaitingStaffConfirm) {
            for (CockpitFocusDto.OpenTaskBrief t : dto.getOpenTasks()) {
                if (t == null) {
                    continue;
                }
                if (WorkspaceTaskLabels.isIntakeReviewLabel(t.getTaskTypeLabel())) {
                    intakeAwaitingStaffConfirm = true;
                    intakeDone = false;
                    dto.setIntakeAwaitingStaffConfirm(true);
                    break;
                }
            }
        }

        boolean hasCarePlanDraft = dto.getPendingDrafts().stream()
                .anyMatch(d -> d != null && "CARE_PLAN".equals(d.getKind()));

        /** 仅已发布生效才算「制定方案」完成；审核中/沟通中/草稿仍停在制定方案 */
        boolean planPublished = false;
        boolean planInPipeline = hasCarePlanDraft;
        LocalDateTime planPublishedAt = null;
        try {
            CarePlanBundleDto bundle = carePlanService.getBundle(tenantId, orgId, peopleId);
            if (bundle != null && bundle.getPlan() != null) {
                String st = bundle.getPlan().getStatus();
                planPublished = CarePlanStatusEnum.ACTIVE.name().equals(st);
                planInPipeline = planPublished
                        || CarePlanStatusEnum.REVIEWED.name().equals(st)
                        || CarePlanStatusEnum.COMMUNICATING.name().equals(st)
                        || CarePlanStatusEnum.DRAFT.name().equals(st)
                        || hasCarePlanDraft;
                if (bundle.getActiveVersion() != null) {
                    planPublishedAt = bundle.getActiveVersion().getPublishedAt();
                }
            }
        } catch (Exception ignored) {
            // ignore
        }

        // 有方案/方案草稿可视为首诊已过；待健管师确认时不可跳过
        if (!intakeDone && !openOnboarding && planInPipeline && !intakeAwaitingStaffConfirm) {
            intakeDone = true;
        }
        if (openOnboarding || intakeAwaitingStaffConfirm) {
            intakeDone = false;
        }
        if (intakeDone) {
            completedAt[2] = intakeAt;
        }

        LocalDateTime periodicAt = null;
        LocalDateTime stageSummaryAt = null;
        boolean periodicDone = false;
        boolean stageDone = false;
        try {
            for (HealthReportListItemDto r : healthReportService.listByPeople(orgId, peopleId, 20)) {
                if (r == null || !HealthReportStatus.PUBLISHED.matches(r.getStatus())) {
                    continue;
                }
                LocalDateTime at = r.getPublishedAt() != null ? r.getPublishedAt() : r.getGmtCreated();
                if (HealthReportPeriodType.WEEK.matches(r.getPeriodType())
                        || HealthReportPeriodType.MONTH.matches(r.getPeriodType())) {
                    periodicDone = true;
                    if (at != null && (periodicAt == null || at.isAfter(periodicAt))) {
                        periodicAt = at;
                    }
                }
                if (HealthReportPeriodType.QUARTER.matches(r.getPeriodType())) {
                    stageDone = true;
                    if (at != null && (stageSummaryAt == null || at.isAfter(stageSummaryAt))) {
                        stageSummaryAt = at;
                    }
                }
            }
        } catch (Exception ignored) {
            // ignore
        }

        if (planPublished) {
            completedAt[3] = planPublishedAt;
            // 进入日常跟进的时间点 = 方案生效时间
            completedAt[4] = planPublishedAt;
        }
        if (periodicDone) {
            completedAt[5] = periodicAt;
        }
        if (stageDone) {
            completedAt[6] = stageSummaryAt;
        }

        boolean archiveDone = true;
        // 出过定期报告视为日常跟进告一段落
        boolean followupDone = periodicDone;
        boolean ended = false;
        boolean[] done = {
            archiveDone, teamDone, intakeDone, planPublished, followupDone, periodicDone, stageDone, ended
        };

        // 曾入组/已有下游服务，但当前不在组：分组节点 broken（打叉），并作为当前卡点
        boolean teamBroken = !teamDone
                && (latestTeamMember != null || intakeDone || planInPipeline || planPublished);
        if (teamBroken) {
            done[1] = false;
        }

        int current = SERVICE_STAGE_CODES.length - 1;
        for (int i = 0; i < done.length; i++) {
            if (!done[i]) {
                current = i;
                break;
            }
        }
        // 方案已生效、定期报告未出：明确停在「日常跟进」
        if (teamDone && intakeDone && planPublished && !periodicDone) {
            current = 4;
        }
        if (teamBroken) {
            current = 1;
        }

        List<CockpitFocusDto.ServiceStageStep> steps = new ArrayList<>();
        for (int i = 0; i < SERVICE_STAGE_CODES.length; i++) {
            CockpitFocusDto.ServiceStageStep step = new CockpitFocusDto.ServiceStageStep();
            step.setCode(SERVICE_STAGE_CODES[i]);
            step.setLabel(SERVICE_STAGE_LABELS[i]);
            step.setCompletedAt(completedAt[i]);
            if (i == 1 && teamBroken) {
                step.setStatus("broken");
                step.setHint("患者已移出健管组，需重新分组后才能继续服务");
            } else if (done[i]) {
                step.setStatus("done");
            } else if (i == current) {
                step.setStatus("current");
                if (i == 2 && intakeAwaitingStaffConfirm) {
                    step.setHint("患者已交卷，请核对确认后再进入制定方案");
                }
            } else {
                step.setStatus("todo");
            }
            steps.add(step);
        }
        dto.setServiceStages(steps);
        dto.setServiceStageIndex(current);
        dto.setServiceStageCode(SERVICE_STAGE_CODES[current]);
        dto.setServiceStageLabel(SERVICE_STAGE_LABELS[current]);
        if (teamBroken) {
            dto.setNeedsCareTeamAssign(true);
        }
    }

    private static LocalDateTime parseFlexibleDateTime(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        String s = raw.trim();
        try {
            return LocalDateTime.parse(s);
        } catch (Exception ignored) {
            // fall through
        }
        try {
            if (s.length() >= 19) {
                return LocalDateTime.parse(s.substring(0, 19).replace(' ', 'T'));
            }
        } catch (Exception ignored) {
            // ignore
        }
        return null;
    }

    private void fillPendingDrafts(CockpitFocusDto dto, String tenantId, String orgId, String peopleId) {
        try {
            CarePlanBundleDto bundle = carePlanService.getBundle(tenantId, orgId, peopleId);
            if (bundle != null && bundle.getDraft() != null) {
                CockpitFocusDto.PendingDraft d = new CockpitFocusDto.PendingDraft();
                d.setKind("CARE_PLAN");
                d.setId(bundle.getDraft().getId());
                String title = bundle.getPlan() != null ? bundle.getPlan().getTitle() : null;
                d.setTitle(StringUtils.hasText(title) ? title : "管理方案草稿");
                String goal = bundle.getPlan() != null ? bundle.getPlan().getGoalSummary() : null;
                String source = bundle.getDraft().getSource();
                d.setSummary(
                        (StringUtils.hasText(goal) ? goal : "待审阅发布")
                                + (StringUtils.hasText(source) ? " · " + source : ""));
                d.setSheetMode("care-plan");
                d.setActionLabel("去审阅方案");
                dto.getPendingDrafts().add(d);
            }
        } catch (Exception ignored) {
            // 焦点快照不因方案失败而中断
        }
        try {
            for (HealthReportListItemDto r : healthReportService.listByPeople(orgId, peopleId, 10)) {
                if (r == null || !HealthReportStatus.DRAFT.matches(r.getStatus())) {
                    continue;
                }
                CockpitFocusDto.PendingDraft d = new CockpitFocusDto.PendingDraft();
                d.setKind("REPORT");
                d.setId(r.getId());
                d.setTitle(StringUtils.hasText(r.getTitle()) ? r.getTitle() : "管理报告草稿");
                String comment = r.getStaffComment();
                d.setSummary(
                        StringUtils.hasText(comment)
                                ? "已有点评草稿，待发布"
                                : (StringUtils.hasText(r.getPeriodTypeLabel())
                                        ? r.getPeriodTypeLabel() + " · 待审阅"
                                        : "待审阅发布"));
                d.setSheetMode("reports");
                d.setActionLabel(StringUtils.hasText(comment) ? "去审阅发布" : "去补点评");
                dto.getPendingDrafts().add(d);
            }
        } catch (Exception ignored) {
            // ignore
        }
    }

    /** 机构级草稿箱：未选患者时右栏展示，超期优先、到期早的在前。 */
    public List<CockpitDraftInboxItemDto> draftInbox(String tenantId, String orgId) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        String staffId = requireStaffId();
        Map<String, String> names = new HashMap<>();
        List<CockpitDraftInboxItemDto> out = new ArrayList<>();
        for (WorkspaceTask task : loadMineOpenTasks(tenantId, orgId, staffId)) {
            if (task == null || !StringUtils.hasText(task.getPeopleId())) {
                continue;
            }
            WorkspaceTaskType type;
            try {
                type = WorkspaceTaskType.require(task.getTaskType());
            } catch (IllegalArgumentException e) {
                continue;
            }
            CockpitDraftInboxItemDto item = new CockpitDraftInboxItemDto();
            switch (type) {
                case PLAN_CREATE -> {
                    item.setKind("CARE_PLAN");
                    item.setSheetMode("care-plan");
                    item.setActionLabel("去制定");
                }
                case PLAN_REVIEW -> {
                    item.setKind("CARE_PLAN");
                    item.setSheetMode("care-plan");
                    item.setActionLabel("去复核");
                }
                case REPORT_REVIEW -> {
                    item.setKind("REPORT");
                    item.setSheetMode("reports");
                    item.setActionLabel("去审阅");
                    item.setReportId(task.getBizKey());
                }
                default -> {
                    continue;
                }
            }
            item.setTaskId(task.getId());
            item.setTaskType(type.name());
            item.setTaskTypeLabel(type.label());
            item.setPeopleId(task.getPeopleId());
            item.setDisplayName(names.computeIfAbsent(task.getPeopleId(), id -> {
                PeopleProfile p = peopleProfileMapper.findById(id);
                return p == null || !StringUtils.hasText(p.getDisplayName()) ? "未命名" : p.getDisplayName();
            }));
            item.setSummary(task.getSummary());
            item.setOverdue(isOverdue(task));
            item.setDueAt(task.getDueAt());
            out.add(item);
        }
        out.sort(Comparator.comparing(CockpitDraftInboxItemDto::isOverdue)
                .reversed()
                .thenComparing(
                        CockpitDraftInboxItemDto::getDueAt, Comparator.nullsLast(Comparator.naturalOrder())));
        return out;
    }

    /** 供简报生成：urgent 前 N 人摘要。 */
    public List<CockpitPriorityCardDto> topUrgent(String tenantId, String orgId, int limit) {
        return priority(tenantId, orgId, "urgent").stream().limit(Math.max(1, limit)).toList();
    }

    /** 当前员工名下 OPEN 任务（assignee = me）。 */
    private List<WorkspaceTask> loadMineOpenTasks(String tenantId, String orgId, String staffId) {
        WorkspaceTaskQuery mine = baseOpenQuery(tenantId, orgId);
        mine.setPool("MINE");
        mine.setAssigneeStaffId(staffId);
        mine.setPageSize(TASK_FETCH);
        return workspaceTaskMapper.listByQuery(mine);
    }

    /**
     * 待入组：公海 OPEN 的首诊待办 + 分配健管组。
     * 标准路径为建档→分组→首诊评估→制定方案；此处卡片供优先名单展示未闭环患者。
     */
    private List<CockpitPriorityCardDto> buildPendingIntakeCards(String tenantId, String orgId) {
        Map<String, CockpitPriorityCardDto> byPeople = new HashMap<>();
        List<String> exclude = doctorPublicExclude();
        WorkspaceTaskQuery pub = baseOpenQuery(tenantId, orgId);
        pub.setPool("PUBLIC");
        pub.setExcludeTaskTypes(exclude.isEmpty() ? null : exclude);
        pub.setPageSize(TASK_FETCH);
        for (WorkspaceTask task : workspaceTaskMapper.listByQuery(pub)) {
            if (task == null || !StringUtils.hasText(task.getTaskType())) {
                continue;
            }
            WorkspaceTaskType type;
            try {
                type = WorkspaceTaskType.require(task.getTaskType());
            } catch (IllegalArgumentException ex) {
                continue;
            }
            boolean onboarding = WorkspaceTaskLabels.isOnboardingFollowUp(type, task.getPayloadJson());
            boolean teamAssign = type == WorkspaceTaskType.TEAM_ASSIGN;
            if (!onboarding && !teamAssign) {
                continue;
            }
            CockpitPriorityCardDto card = ensureCard(byPeople, task.getPeopleId(), null);
            if (!StringUtils.hasText(card.getDisplayName())) {
                PeopleProfile p = peopleProfileMapper.findById(task.getPeopleId());
                card.setDisplayName(p == null ? task.getPeopleId() : p.getDisplayName());
            }
            fillProfile(card);
            fillTeamIfMissing(card, orgId, task.getPeopleId());
            card.getTaskIds().add(task.getId());
            addBadge(card, type.name());
            addBadge(card, "PUBLIC");
            if (onboarding) {
                addBadge(card, "ONBOARDING");
            }
            String label = taskLabel(task, type);
            addTaskType(card, type, label);
            if (onboarding) {
                card.getReasonDetails().add("请先完成首诊，了解情况后再分配健管组");
            } else {
                card.getReasonDetails().add("首诊已完成，请按患者情况分配健管组");
            }
            touchLatestTaskAt(card, task.getOpenedAt());
            bumpMaxPriority(card, effectivePriority(task, type));
            if (isOverdue(task)) {
                addBadge(card, "OVERDUE");
                card.setOverdueTaskCount(card.getOverdueTaskCount() + 1);
            }
        }

        List<CockpitPriorityCardDto> all = new ArrayList<>();
        for (CockpitPriorityCardDto card : byPeople.values()) {
            int open = card.getTaskIds() == null ? 0 : card.getTaskIds().size();
            if (open <= 0) {
                continue;
            }
            fillCardDiseases(card, tenantId);
            card.setOpenTaskCount(open);
            if (!StringUtils.hasText(card.getMaxTaskPriority())) {
                card.setMaxTaskPriority(WorkspaceTaskPriority.LOW.name());
            }
            card.setUrgencyScore(packUrgencyScore(card));
            card.setTopReason(topReasonPendingIntake(card));
            card.setBucket("intake");
            all.add(card);
        }
        all.sort(Comparator.comparingInt(CockpitPriorityCardDto::getUrgencyScore)
                .reversed()
                .thenComparing(c -> c.getDisplayName() == null ? "" : c.getDisplayName()));
        return all;
    }

    private static String topReasonPendingIntake(CockpitPriorityCardDto card) {
        List<String> b = card.getBadges();
        if (b.contains("ONBOARDING") || b.contains("FOLLOW_UP")) {
            return "请先完成首诊";
        }
        if (b.contains("TEAM_ASSIGN")) {
            return "待分配健管组";
        }
        if (b.contains("OVERDUE")) {
            return "任务已超期";
        }
        return "待入组";
    }

    /** 焦点面板：公共池 + 我的池中该患者的 OPEN（便于看到机构侧全部待办）。 */
    private List<WorkspaceTask> loadVisibleOpenTasks(
            String tenantId, String orgId, String staffId, List<String> exclude) {
        List<WorkspaceTask> out = new ArrayList<>();
        WorkspaceTaskQuery pub = baseOpenQuery(tenantId, orgId);
        pub.setPool("PUBLIC");
        pub.setExcludeTaskTypes(exclude.isEmpty() ? null : exclude);
        pub.setPageSize(TASK_FETCH);
        out.addAll(workspaceTaskMapper.listByQuery(pub));

        WorkspaceTaskQuery mine = baseOpenQuery(tenantId, orgId);
        mine.setPool("MINE");
        mine.setAssigneeStaffId(staffId);
        mine.setPageSize(TASK_FETCH);
        out.addAll(workspaceTaskMapper.listByQuery(mine));
        return out;
    }

    private static WorkspaceTaskQuery baseOpenQuery(String tenantId, String orgId) {
        WorkspaceTaskQuery q = new WorkspaceTaskQuery();
        q.setTenantId(tenantId);
        q.setOrgId(orgId);
        q.setStatus(WorkspaceTaskStatus.OPEN.name());
        q.setOffset(0);
        return q;
    }

    private CockpitPriorityCardDto ensureCard(
            Map<String, CockpitPriorityCardDto> byPeople, String peopleId, String displayName) {
        return byPeople.computeIfAbsent(peopleId, id -> {
            CockpitPriorityCardDto card = new CockpitPriorityCardDto();
            card.setPeopleId(id);
            card.setDisplayName(displayName);
            card.setBadges(new ArrayList<>());
            card.setTaskIds(new ArrayList<>());
            card.setTaskTypes(new ArrayList<>());
            card.setTaskTypeLabels(new ArrayList<>());
            return card;
        });
    }

    private void fillProfile(CockpitPriorityCardDto card) {
        if (StringUtils.hasText(card.getGender())
                && StringUtils.hasText(card.getDisplayName())
                && card.getAge() != null) {
            return;
        }
        PeopleProfile p = peopleProfileMapper.findById(card.getPeopleId());
        if (p == null) {
            return;
        }
        if (!StringUtils.hasText(card.getDisplayName())) {
            card.setDisplayName(p.getDisplayName());
        }
        if (!StringUtils.hasText(card.getGender())) {
            card.setGender(p.getGender());
        }
        if (card.getAge() == null && p.getBirthday() != null) {
            card.setAge(Period.between(p.getBirthday(), LocalDate.now(JobCronSupport.ZONE)).getYears());
        }
    }

    private void fillCardDiseases(CockpitPriorityCardDto card, String tenantId) {
        if (!card.getDiseaseLabels().isEmpty()) {
            return;
        }
        try {
            for (DiseaseArchiveViewDto row : diseaseArchiveService.list(tenantId, card.getPeopleId())) {
                if (StringUtils.hasText(row.getDiseaseCode())) {
                    card.getDiseaseLabels().add(DiseaseCodeLabels.label(row.getDiseaseCode()));
                }
            }
        } catch (Exception ignored) {
            // 病种读取失败不影响卡片
        }
    }

    /** 展示文案：随访按 followupType 细分；方案复评见 {@link WorkspaceTaskLabels}。 */
    private static String taskLabel(WorkspaceTask task, WorkspaceTaskType type) {
        return WorkspaceTaskLabels.of(type, task.getPayloadJson());
    }

    private static void addTaskType(CockpitPriorityCardDto card, WorkspaceTaskType type, String label) {
        Set<String> codes = new LinkedHashSet<>(card.getTaskTypes());
        Set<String> labels = new LinkedHashSet<>(card.getTaskTypeLabels());
        codes.add(type.name());
        labels.add(label);
        card.setTaskTypes(new ArrayList<>(codes));
        card.setTaskTypeLabels(new ArrayList<>(labels));
    }

    private static void touchLatestTaskAt(CockpitPriorityCardDto card, LocalDateTime openedAt) {
        if (openedAt == null) {
            return;
        }
        if (card.getLatestTaskAt() == null || openedAt.isAfter(card.getLatestTaskAt())) {
            card.setLatestTaskAt(openedAt);
        }
    }

    private void fillDiseases(CockpitFocusDto dto, String tenantId, String peopleId) {
        List<String> codes = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (DiseaseArchiveViewDto row : diseaseArchiveService.list(tenantId, peopleId)) {
            if (!StringUtils.hasText(row.getDiseaseCode())) {
                continue;
            }
            codes.add(row.getDiseaseCode());
            labels.add(DiseaseCodeLabels.label(row.getDiseaseCode()));
        }
        dto.setDiseaseCodes(codes);
        dto.setDiseaseLabels(labels);
    }

    private void fillArchiveCompleteness(CockpitFocusDto dto, String tenantId, String peopleId) {
        try {
            ArchiveCompletenessDto c = archiveCompletenessService.compute(tenantId, peopleId);
            dto.setArchiveCompletenessPercent(c.getPercent());
            dto.setArchiveFilledCount(c.getFilledCount());
            dto.setArchiveTotalCount(c.getTotalCount());
        } catch (Exception ignored) {
            // 完整度失败不阻断焦点面板
        }
    }

    private void fillAssessmentTags(CockpitFocusDto dto, String tenantId, String orgId, String peopleId) {
        for (AssessmentTagView view : assessmentTagAssembler.assemble(tenantId, orgId, peopleId)) {
            CockpitFocusDto.AssessmentTag tag = new CockpitFocusDto.AssessmentTag();
            tag.setEngineCode(view.getEngineCode());
            tag.setDiseaseCode(view.getDiseaseCode());
            tag.setCategory(view.getCategory());
            tag.setTier(view.getTier());
            tag.setText(view.getText());
            tag.setTone(view.getTone());
            tag.setTitle(view.getTitle());
            dto.getAssessmentTags().add(tag);
        }
    }

    private record BloodPressure(String text, LocalDateTime recordedAt, boolean high) {}

    private void fillMedWindow(CockpitFocusDto dto, AdherencePatientDetailDto detail) {
        List<AdherenceDayPointDto> days = detail.getDays();
        if (days == null || days.isEmpty()) {
            return;
        }
        int due = 0;
        int taken = 0;
        int from = Math.max(0, days.size() - 7);
        for (int i = from; i < days.size(); i++) {
            due += days.get(i).getMedDue();
            taken += days.get(i).getMedTakenDose();
        }
        if (due > 0) {
            dto.setMedRate7d(Math.round(100.0d * taken / due) / 100.0d);
        }
        int streak = 0;
        for (int i = days.size() - 1; i >= 0; i--) {
            AdherenceDayPointDto d = days.get(i);
            if (d.getMedDue() <= 0) {
                continue;
            }
            if (!d.isMedIncomplete()) {
                break;
            }
            streak++;
        }
        dto.setMedMissStreakDays(streak);
    }

    private void fillLifestyle(CockpitFocusDto dto, String tenantId, String peopleId) {
        try {
            AdherenceLifestyleMetricsDto ls =
                    adherenceQueryService.lifestyle7d(tenantId, peopleId, LocalDate.now(JobCronSupport.ZONE));
            dto.setDietDays7d(ls.getDietDays7d());
            dto.setExerciseDays7d(ls.getExerciseDays7d());
        } catch (Exception ignored) {
            // 生活方式读取失败不阻断焦点面板
        }
    }

    private String resolveAllergyText(String tenantId, String peopleId) {
        try {
            AllergyStatusEnum status = allergyQueryService.status(tenantId, peopleId);
            if (status == AllergyStatusEnum.HAS) {
                List<String> names = allergyQueryService.activeNames(peopleId);
                return names.isEmpty() ? status.label() : String.join("、", names);
            }
            return status.label();
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 近 7 日方案完成率最低的客户（仅含执行中方案），升序。 */
    public List<AdherencePatientItemDto> lowestAdherence(String tenantId, String orgId, int limit) {
        return myUniverse(tenantId, orgId).stream()
                .filter(i -> i.getPlan() != null && i.getPlan().isHasActivePlan() && i.getPlan().getRate7d() != null)
                .sorted(Comparator.comparingDouble((AdherencePatientItemDto i) -> i.getPlan().getRate7d())
                        .thenComparing(i -> -i.getPlan().getStreakDays()))
                .limit(Math.max(1, limit))
                .toList();
    }

    /** 方案执行期在 withinDays 天内结束的客户，按到期日升序。 */
    public List<AdherencePatientItemDto> plansEndingSoon(String tenantId, String orgId, int withinDays) {
        LocalDate today = LocalDate.now(JobCronSupport.ZONE);
        LocalDate until = today.plusDays(Math.max(0, withinDays));
        return myUniverse(tenantId, orgId).stream()
                .filter(i -> i.getPlanEndDate() != null
                        && !i.getPlanEndDate().isBefore(today)
                        && !i.getPlanEndDate().isAfter(until))
                .sorted(Comparator.comparing(AdherencePatientItemDto::getPlanEndDate))
                .toList();
    }

    /** 主责健管组下的客户；不是任何组主责时退回机构可见范围。 */
    private List<AdherencePatientItemDto> myUniverse(String tenantId, String orgId) {
        orgWorkspaceService.requireOrgWorkspaceAccess(orgId);
        String staffId = requireStaffId();
        List<AdherencePatientItemDto> all =
                adherenceQueryService.listUniverse(tenantId, orgId, LocalDate.now(JobCronSupport.ZONE));
        Set<String> teamIds = new LinkedHashSet<>();
        for (CareTeam team : careTeamMapper.listByPrimaryCareManager(orgId, staffId)) {
            teamIds.add(team.getId());
        }
        if (teamIds.isEmpty()) {
            return all;
        }
        return all.stream().filter(i -> teamIds.contains(i.getCareTeamId())).toList();
    }

    /** 简报用：某人近况事实短句（最新血压、打卡 / 服药连续未完成）。 */
    public List<String> briefFacts(String tenantId, String orgId, String peopleId) {
        List<String> out = new ArrayList<>();
        BloodPressure bp = resolveBloodPressure(tenantId, orgId, peopleId);
        if (bp != null && bp.recordedAt() != null
                && !bp.recordedAt().toLocalDate().isBefore(LocalDate.now(JobCronSupport.ZONE).minusDays(2))) {
            out.add("最近血压 " + bp.text() + (bp.high() ? "（偏高）" : "")
                    + "，测于 " + bp.recordedAt().toLocalDate() + " " + bp.recordedAt().toLocalTime().withNano(0).withSecond(0));
        }
        try {
            AdherencePatientDetailDto detail = adherenceQueryService.patientDetail(tenantId, orgId, peopleId, null, 7);
            if (detail.getPlan() != null && detail.getPlan().getStreakDays() >= 2) {
                out.add("方案打卡连续 " + detail.getPlan().getStreakDays() + " 天未完成");
            }
            CockpitFocusDto tmp = new CockpitFocusDto();
            fillMedWindow(tmp, detail);
            if (tmp.getMedMissStreakDays() >= 2) {
                out.add("服药连续 " + tmp.getMedMissStreakDays() + " 天未按时完成");
            }
        } catch (Exception ignored) {
            // 依从读取失败时只给血压
        }
        return out;
    }

    private BloodPressure resolveBloodPressure(String tenantId, String orgId, String peopleId) {
        try {
            BigDecimal sys = null;
            BigDecimal dia = null;
            LocalDateTime sysAt = null;
            LocalDateTime diaAt = null;
            for (MetricLatestSlotDto slot : metricService.latest(tenantId, orgId, peopleId)) {
                if (MetricTypeEnum.BLOOD_PRESSURE_SYS.matches(slot.metricType())) {
                    if (sysAt == null || (slot.recordedAt() != null && slot.recordedAt().isAfter(sysAt))) {
                        sys = slot.value();
                        sysAt = slot.recordedAt();
                    }
                }
                if (MetricTypeEnum.BLOOD_PRESSURE_DIA.matches(slot.metricType())) {
                    if (diaAt == null || (slot.recordedAt() != null && slot.recordedAt().isAfter(diaAt))) {
                        dia = slot.value();
                        diaAt = slot.recordedAt();
                    }
                }
            }
            if (sys == null && dia == null) {
                return null;
            }
            String sysText = sys == null ? "-" : stripTrailingZero(sys);
            String diaText = dia == null ? "-" : stripTrailingZero(dia);
            boolean high = (sys != null && sys.intValue() >= BP_HIGH_SYS)
                    || (dia != null && dia.intValue() >= BP_HIGH_DIA);
            LocalDateTime at = sysAt != null ? sysAt : diaAt;
            return new BloodPressure(sysText + "/" + diaText + " mmHg", at, high);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String stripTrailingZero(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private void fillTeamIfMissing(CockpitPriorityCardDto card, String orgId, String peopleId) {
        if (StringUtils.hasText(card.getCareTeamId())) {
            return;
        }
        CareTeamMember member = careTeamMemberMapper.findPeopleInOrg(orgId, peopleId);
        if (member == null) {
            return;
        }
        card.setCareTeamId(member.getTeamId());
        CareTeam team = careTeamMapper.findById(member.getTeamId());
        card.setCareTeamName(team == null ? null : team.getName());
    }

    private static void addBadge(CockpitPriorityCardDto card, String badge) {
        if (!StringUtils.hasText(badge)) {
            return;
        }
        Set<String> set = new LinkedHashSet<>(card.getBadges());
        set.add(badge);
        card.setBadges(new ArrayList<>(set));
    }

    private static boolean isOverdue(WorkspaceTask task) {
        return task.getDueAt() != null && task.getDueAt().isBefore(LocalDateTime.now(JobCronSupport.ZONE));
    }

    /**
     * 选出本行状态依据的任务：逾期任务优先，同类里取最早截止；
     * 指标/运动异常的摘要单独留给原因列，避免被更早的普通逾期盖掉。
     */
    private static void rememberFocus(
            CockpitPriorityCardDto card, WorkspaceTask task, WorkspaceTaskType type, String label) {
        boolean overdue = isOverdue(task);
        LocalDateTime due = task.getDueAt();
        boolean focusOverdue = card.getFocusDueAt() != null
                && card.getFocusDueAt().isBefore(LocalDateTime.now(JobCronSupport.ZONE));
        boolean take = !StringUtils.hasText(card.getFocusTaskType());
        if (!take && overdue && !focusOverdue) {
            take = true;
        } else if (!take && overdue == focusOverdue && due != null
                && (card.getFocusDueAt() == null || due.isBefore(card.getFocusDueAt()))) {
            take = true;
        } else if (!take && card.getFocusDueAt() == null && due != null) {
            take = true;
        }
        if (take) {
            card.setFocusDueAt(due);
            card.setScheduledAt(plannedAt(task.getPayloadJson()));
            card.setFocusTitle(blankToNull(task.getTitle()));
            card.setFocusTaskType(type.name());
            if (!isAlertSummary(card.getFocusSummary())) {
                card.setFocusSummary(businessSummary(task, label));
            }
        }
        if (type == WorkspaceTaskType.METRIC_ALERT || type == WorkspaceTaskType.EXERCISE_ALERT) {
            String alertSummary = businessSummary(task, label);
            if (StringUtils.hasText(alertSummary)) {
                card.setFocusSummary(alertSummary);
            }
        }
    }

    private static boolean isAlertSummary(String summary) {
        return StringUtils.hasText(summary)
                && (summary.startsWith("指标异常") || summary.startsWith("运动不适"));
    }

    private static String businessSummary(WorkspaceTask task, String label) {
        String summary = blankToNull(task.getSummary());
        if (summary != null && !"任务已超期".equals(summary)) {
            if (StringUtils.hasText(label) && !summary.startsWith(label)) {
                return label + "：" + summary;
            }
            return summary;
        }
        String title = blankToNull(task.getTitle());
        if (title != null && !"任务已超期".equals(title)) {
            return title;
        }
        return StringUtils.hasText(label) ? label : null;
    }

    private static LocalDateTime plannedAt(String payloadJson) {
        try {
            JsonNode root = JsonUtils.readTree(payloadJson);
            JsonNode node = root == null ? null : root.get("plannedAt");
            if (node == null || node.isNull() || !StringUtils.hasText(node.asText())) {
                return null;
            }
            String raw = node.asText().trim().replace(' ', 'T');
            if (raw.length() == 16) {
                raw = raw + ":00";
            }
            return LocalDateTime.parse(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String blankToNull(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        return value.trim();
    }

    /**
     * 有效优先级：患者申请抬到 HIGH；其余用类型默认（不依赖历史全 HIGH 的库内字段）。
     */
    private static WorkspaceTaskPriority effectivePriority(WorkspaceTask task, WorkspaceTaskType type) {
        if ("PATIENT_REQUEST".equals(task.getSource())) {
            return WorkspaceTaskPriority.HIGH;
        }
        return type.defaultPriority();
    }

    private static void bumpMaxPriority(CockpitPriorityCardDto card, WorkspaceTaskPriority priority) {
        WorkspaceTaskPriority current = StringUtils.hasText(card.getMaxTaskPriority())
                ? WorkspaceTaskPriority.fromStored(card.getMaxTaskPriority())
                : null;
        WorkspaceTaskPriority next = WorkspaceTaskPriority.max(current, priority);
        if (next != null) {
            card.setMaxTaskPriority(next.name());
        }
    }

    /** 超期数×1_000_000 + 优先级权重×1_000 + 待办数 */
    private static int packUrgencyScore(CockpitPriorityCardDto card) {
        int overdue = Math.max(0, card.getOverdueTaskCount());
        int pri = WorkspaceTaskPriority.fromStored(card.getMaxTaskPriority()).weight();
        int open = Math.max(0, card.getOpenTaskCount());
        return overdue * 1_000_000 + pri * 1_000 + open;
    }

    private static String topReason(CockpitPriorityCardDto card) {
        List<String> b = card.getBadges();
        if (b.contains("PATIENT_REQUEST")) {
            return "患者申请回访";
        }
        if (b.contains("OVERDUE")) {
            return "任务已超期";
        }
        if (b.contains("METRIC_ALERT")) {
            return "指标异常待跟进";
        }
        // 交卷待确认须压过制定方案，避免左栏副文案与角标互相打架
        if (b.contains("INTAKE_REVIEW")
                || (card.getTaskTypeLabels() != null
                        && card.getTaskTypeLabels().stream()
                                .anyMatch(WorkspaceTaskLabels::isIntakeReviewLabel))) {
            return WorkspaceTaskLabels.INTAKE_REVIEW_LABEL;
        }
        if (b.contains("FOLLOW_UP")) {
            if (card.getTaskTypeLabels().contains(FollowupType.ONBOARDING.label())) {
                return FollowupType.ONBOARDING.label();
            }
            if (card.getTaskTypeLabels().contains(WorkspaceTaskLabels.CHECKIN_FOLLOWUP_LABEL)) {
                return WorkspaceTaskLabels.CHECKIN_FOLLOWUP_LABEL;
            }
            return "定期随访";
        }
        if (card.getTaskTypeLabels().contains(WorkspaceTaskLabels.PLAN_RENEW_LABEL)) {
            return WorkspaceTaskLabels.PLAN_RENEW_LABEL;
        }
        if (b.contains("PLAN_CREATE")) {
            return "待制定方案";
        }
        if (b.contains("PLAN_REVIEW")) {
            return "方案待复核";
        }
        if (b.contains("REPORT_REVIEW")) {
            return "报告待审阅";
        }
        if (b.contains("TEAM_ASSIGN")) {
            return "待分配健管组";
        }
        return "今日关注";
    }

    /**
     * bucket 仅用于「立即处理」内部区分高紧迫；「我的关注」已改为个人重点关注列表，不再用此分桶。
     */
    private static String classifyBucket(CockpitPriorityCardDto card) {
        List<String> b = card.getBadges();
        if (b.contains("PATIENT_REQUEST")
                || b.contains("OVERDUE")
                || b.contains("METRIC_ALERT")
                || WorkspaceTaskPriority.HIGH.name().equals(card.getMaxTaskPriority())) {
            return "urgent";
        }
        return "watch";
    }

    private static boolean matchTab(String tab, CockpitPriorityCardDto card) {
        // watch 走独立的 buildWatchedCards，不经过此处
        if ("urgent".equals(tab) || "mine".equals(tab)) {
            return card.getOpenTaskCount() > 0;
        }
        return true;
    }

    private static String normalizeTab(String tab) {
        if (!StringUtils.hasText(tab)) {
            return "urgent";
        }
        String t = tab.trim().toLowerCase(Locale.ROOT);
        // 待入组 Tab 已下线：旧客户端/书签回落到立即处理
        if ("intake".equals(t)) {
            return "urgent";
        }
        if ("urgent".equals(t) || "watch".equals(t) || "mine".equals(t)) {
            return t;
        }
        throw new BusinessException(400, "未知 tab，可选 urgent / watch / mine");
    }

    private List<String> doctorPublicExclude() {
        Set<String> roles = currentRoles();
        boolean doctorOnly = roles.contains(StaffRoleEnum.DOCTOR.name())
                && !roles.contains(StaffRoleEnum.CARE_MANAGER.name())
                && !roles.contains(StaffRoleEnum.TENANT_ADMIN.name());
        if (!doctorOnly) {
            return List.of();
        }
        List<String> exclude = new ArrayList<>();
        for (WorkspaceTaskType type : WorkspaceTaskType.values()) {
            if (type.doctorPublicHidden()) {
                exclude.add(type.name());
            }
        }
        return exclude;
    }

    private static Set<String> currentRoles() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getRoles() == null) {
            return Set.of();
        }
        return ctx.getRoles();
    }

    private static String requireStaffId() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getStaffId() == null) {
            throw new BusinessException(401, "缺少员工上下文");
        }
        return ctx.getStaffId();
    }
}
