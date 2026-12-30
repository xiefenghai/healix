package com.healix.core.followup.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.healix.common.domain.EntityMeta;
import com.healix.common.util.JsonUtils;
import com.healix.core.adherence.service.AdherenceQueryService;
import com.healix.core.adherence.service.AdherenceQueryService.PlanMissStreak;
import com.healix.core.followup.catalog.FollowupRecordSource;
import com.healix.core.followup.catalog.FollowupRecordStatus;
import com.healix.core.followup.catalog.FollowupRecordType;
import com.healix.core.followup.catalog.FollowupType;
import com.healix.core.followup.domain.FollowupRecord;
import com.healix.core.followup.mapper.FollowupRecordMapper;
import com.healix.core.job.support.JobCronSupport;
import com.healix.core.patient.domain.PatientCareAssignment;
import com.healix.core.patient.mapper.PatientCareAssignmentMapper;
import com.healix.core.worktask.catalog.WorkspaceTaskStatus;
import com.healix.core.worktask.catalog.WorkspaceTaskType;
import com.healix.core.worktask.domain.WorkspaceTask;
import com.healix.core.worktask.mapper.WorkspaceTaskMapper;
import com.healix.core.worktask.support.WorkspaceTaskLabels;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

/**
 * 打卡跟进：方案连续 {@link #THRESHOLD_DAYS} 个应打日未完成时，自动开方案执行随访 + FOLLOW_UP 待办，
 * 由健管师了解未打卡原因。
 *
 * <p>同一轮连续未打卡只开一次；办结或取消后，需患者恢复完整打卡且再次连续 3 天未完成才会重开。
 */
@Service
@RequiredArgsConstructor
public class CheckinFollowupService {

    public static final int THRESHOLD_DAYS = 3;

    private final AdherenceQueryService adherenceQueryService;
    private final FollowupRecordMapper followupRecordMapper;
    private final WorkspaceTaskMapper workspaceTaskMapper;
    private final PatientCareAssignmentMapper careAssignmentMapper;

    /**
     * 统计截至 scanDay 前一天的未打卡情况（扫描在凌晨执行，当天尚未开始打卡）。
     *
     * @return 新开打卡跟进时为 true
     */
    public boolean syncForScan(String tenantId, String orgId, String peopleId, LocalDate scanDay) {
        LocalDate through = scanDay.minusDays(1);
        PlanMissStreak streak = adherenceQueryService.lookupPlanMissStreak(tenantId, peopleId, through);
        if (!streak.inWindow() || streak.streakDays() < THRESHOLD_DAYS) {
            return false;
        }

        List<FollowupRecord> history = followupRecordMapper.listPlanAdherenceByPeople(orgId, peopleId, 1);
        FollowupRecord latest = history == null || history.isEmpty() ? null : history.get(0);
        if (latest != null && FollowupRecordStatus.OPEN.matches(latest.getStatus())) {
            refreshOpenTask(latest, streak.streakDays());
            return false;
        }
        for (WorkspaceTask task : workspaceTaskMapper.listOpenByPeople(orgId, peopleId)) {
            if (WorkspaceTaskType.FOLLOW_UP.matches(task.getTaskType())
                    && FollowupType.PLAN_ADHERENCE.name().equals(
                            WorkspaceTaskLabels.followupTypeFromPayload(task.getPayloadJson()))) {
                return false;
            }
        }
        if (latest != null && !recoveredSince(tenantId, peopleId, latest, streak.planStart(), through)) {
            return false;
        }
        open(tenantId, orgId, peopleId, scanDay, streak.streakDays());
        return true;
    }

    private boolean recoveredSince(
            String tenantId, String peopleId, FollowupRecord latest, LocalDate planStart, LocalDate through) {
        LocalDateTime closedAt = latest.getCompletedAt() != null ? latest.getCompletedAt() : latest.getGmtModified();
        if (closedAt == null) {
            return true;
        }
        LocalDate closedDay = closedAt.toLocalDate();
        if (planStart != null && planStart.isAfter(closedDay)) {
            return true;
        }
        return adherenceQueryService.hasCompletedDueDayBetween(tenantId, peopleId, closedDay, through);
    }

    private void refreshOpenTask(FollowupRecord record, int streakDays) {
        if (!FollowupRecordSource.CHECKIN_MISS.matches(record.getSource())
                || !StringUtils.hasText(record.getWorkspaceTaskId())) {
            return;
        }
        WorkspaceTask task = workspaceTaskMapper.findById(record.getWorkspaceTaskId());
        if (task == null || !WorkspaceTaskStatus.OPEN.matches(task.getStatus())) {
            return;
        }
        Map<String, Object> payload = JsonUtils.fromJson(task.getPayloadJson(), new TypeReference<>() {});
        payload = payload == null ? new LinkedHashMap<>() : new LinkedHashMap<>(payload);
        if (String.valueOf(streakDays).equals(String.valueOf(payload.get("missedCheckinDays")))) {
            return;
        }
        payload.put("missedCheckinDays", streakDays);
        workspaceTaskMapper.updatePayload(task.getId(), summary(streakDays), JsonUtils.toJson(payload));
    }

    private void open(String tenantId, String orgId, String peopleId, LocalDate scanDay, int streakDays) {
        WorkspaceTaskType type = WorkspaceTaskType.FOLLOW_UP;
        FollowupType followupType = FollowupType.PLAN_ADHERENCE;
        LocalDateTime now = LocalDateTime.now(JobCronSupport.ZONE);
        LocalDateTime dueAt = scanDay.plusDays(Math.max(0, type.dueDaysInclusive() - 1))
                .atTime(LocalTime.of(23, 59, 59));
        PatientCareAssignment assignment = careAssignmentMapper.find(tenantId, peopleId);
        String assignee = assignment != null && StringUtils.hasText(assignment.getPrimaryCareManagerStaffId())
                ? assignment.getPrimaryCareManagerStaffId()
                : null;
        String summary = summary(streakDays);

        FollowupRecord record = new FollowupRecord();
        record.setTenantId(tenantId);
        record.setOrgId(orgId);
        record.setPeopleId(peopleId);
        record.setRecordType(FollowupRecordType.PERIODIC.name());
        record.setSource(FollowupRecordSource.CHECKIN_MISS.name());
        record.setStatus(FollowupRecordStatus.OPEN.name());
        record.setTitle(WorkspaceTaskLabels.CHECKIN_FOLLOWUP_LABEL);
        record.setSummary(summary);
        record.setPlannedAt(scanDay.atTime(LocalTime.of(9, 0)));
        record.setAssigneeStaffId(assignee);
        record.setContentJson(JsonUtils.toJson(Map.of("followupType", followupType.name())));
        record.setDueAt(dueAt);
        EntityMeta.onCreate(record);

        WorkspaceTask task = new WorkspaceTask();
        task.setTenantId(tenantId);
        task.setOrgId(orgId);
        task.setPeopleId(peopleId);
        task.setTaskType(type.name());
        task.setBizKey("FU:" + record.getId());
        task.setStatus(WorkspaceTaskStatus.OPEN.name());
        task.setPriority(type.defaultPriority().name());
        task.setAssigneeStaffId(assignee);
        task.setTitle(WorkspaceTaskLabels.CHECKIN_FOLLOWUP_LABEL);
        task.setSummary(summary);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("followupId", record.getId());
        payload.put("followupType", followupType.name());
        payload.put("checkinFollowup", true);
        payload.put("missedCheckinDays", streakDays);
        task.setPayloadJson(JsonUtils.toJson(payload));
        task.setSource(FollowupRecordSource.CHECKIN_MISS.name());
        task.setOpenedAt(now);
        task.setDueAt(dueAt);
        EntityMeta.onCreate(task);

        record.setWorkspaceTaskId(task.getId());
        followupRecordMapper.insert(record);
        workspaceTaskMapper.insert(task);
    }

    static String summary(int streakDays) {
        return "连续 " + streakDays + " 天未完成打卡，请了解原因";
    }
}
