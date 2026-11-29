package com.healix.core.careplan.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.domain.EntityMeta;
import com.healix.common.exception.BusinessException;
import com.healix.common.util.JsonUtils;
import com.healix.core.archive.service.ArchiveAccessService;
import com.healix.core.careplan.domain.CarePlan;
import com.healix.core.careplan.domain.CarePlanTask;
import com.healix.core.careplan.domain.CarePlanTaskCheckin;
import com.healix.core.careplan.domain.CarePlanVersion;
import com.healix.core.careplan.dto.CarePlanCheckinViewDto;
import com.healix.core.careplan.dto.CarePlanDailyCheckinSummaryDto;
import com.healix.core.careplan.dto.CarePlanTodayDto;
import com.healix.core.careplan.dto.CarePlanTodayTaskDto;
import com.healix.core.careplan.enums.CarePlanCheckinStatusEnum;
import com.healix.core.careplan.enums.CarePlanStatusEnum;
import com.healix.core.careplan.mapper.CarePlanMapper;
import com.healix.core.careplan.mapper.CarePlanTaskCheckinMapper;
import com.healix.core.careplan.mapper.CarePlanTaskMapper;
import com.healix.core.careplan.mapper.CarePlanVersionMapper;
import com.healix.core.careplan.support.CarePlanDueSupport;
import com.healix.core.careplan.support.CarePlanHealthGoalsSupport;
import com.healix.core.careplan.support.CarePlanPhaseGoalsSupport;
import com.healix.core.careplan.support.CarePlanPromptContextSupport;
import com.healix.core.careplan.support.CarePlanSchemaVersions;
import com.healix.core.careplan.support.MetricTaskRules;
import com.healix.core.goal.domain.PeopleHealthGoal;
import com.healix.core.goal.mapper.PeopleHealthGoalMapper;
import com.healix.core.worktask.service.WorkspaceTaskGenerator;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

@Slf4j
@Service
@RequiredArgsConstructor
public class CarePlanCheckinService {

    public static final String SYSTEM_CHECKIN_NOTE = "系统自动完成";

    private final CarePlanMapper carePlanMapper;
    private final CarePlanVersionMapper versionMapper;
    private final CarePlanTaskMapper taskMapper;
    private final CarePlanTaskCheckinMapper checkinMapper;
    private final PeopleHealthGoalMapper healthGoalMapper;
    private final ArchiveAccessService archiveAccessService;
    private final ObjectProvider<WorkspaceTaskGenerator> workspaceTaskGenerator;

    public CarePlanTodayDto getPatientToday(String tenantId, String peopleId, LocalDate date) {
        LocalDate day = date != null ? date : LocalDate.now();
        CarePlanTodayDto out = new CarePlanTodayDto();
        out.setDate(day);
        fillPrimaryAppeal(out, tenantId, peopleId);
        CarePlan plan = carePlanMapper.findByTenantAndPeople(tenantId, peopleId);
        if (plan == null
                || !CarePlanStatusEnum.ACTIVE.name().equals(plan.getStatus())
                || !StringUtils.hasText(plan.getCurrentVersionId())) {
            out.setTasks(List.of());
            return out;
        }
        CarePlanVersion version = versionMapper.findById(plan.getCurrentVersionId());
        if (version == null) {
            out.setTasks(List.of());
            return out;
        }

        LocalDate planStart =
                version.getPublishedAt() != null ? version.getPublishedAt().toLocalDate() : day;
        int horizonDays = CarePlanDueSupport.resolveHorizonDays(version.getExecutionJson());
        // 查询日不在执行窗口（发布前 / 已过周期）→ 当日无执行中方案
        if (!CarePlanDueSupport.isWithinHorizon(day, planStart, horizonDays)) {
            out.setTasks(List.of());
            return out;
        }

        out.setPlanId(plan.getId());
        out.setPlanTitle(plan.getTitle());
        out.setGoalSummary(plan.getGoalSummary());
        JsonNode phaseGoals = JsonUtils.readTree(
                version.getPhaseGoalsJson() == null || version.getPhaseGoalsJson().isBlank()
                        ? "{}"
                        : version.getPhaseGoalsJson());
        if (CarePlanPhaseGoalsSupport.isEmpty(phaseGoals)) {
            JsonNode snap = JsonUtils.readTree(
                    version.getContextSnapshotJson() == null || version.getContextSnapshotJson().isBlank()
                            ? "{}"
                            : version.getContextSnapshotJson());
            if (snap != null && !CarePlanPhaseGoalsSupport.isEmpty(snap.get("phaseGoals"))) {
                phaseGoals = snap.get("phaseGoals");
            }
        }
        ObjectNode goalsView = CarePlanHealthGoalsSupport.stripForPatient(
                CarePlanHealthGoalsSupport.toV9View(phaseGoals, version.getId()));
        out.setPhaseGoals(goalsView);
        out.setHealthGoals(goalsView);
        out.setVersionNo(version.getVersionNo());
        out.setSchemaVersion(
                version.getSchemaVersion() != null ? version.getSchemaVersion() : CarePlanSchemaVersions.CURRENT);
        out.setVersionLabel(CarePlanSchemaVersions.label(out.getSchemaVersion()));

        List<CarePlanTask> tasks = taskMapper.listActiveByPeople(tenantId, peopleId);
        List<CarePlanTaskCheckin> checkins = checkinMapper.listByPeopleDate(tenantId, peopleId, day);
        Map<String, CarePlanTaskCheckin> checkinByTaskSlot = indexCheckins(checkins);

        List<CarePlanTodayTaskDto> taskDtos = new ArrayList<>();
        int done = 0;
        int skipped = 0;
        int pending = 0;
        for (CarePlanTask task : tasks) {
            if (!CarePlanDueSupport.isDueOnDate(task, day, planStart, horizonDays)) {
                continue;
            }
            String slot = CarePlanDueSupport.resolveTimeSlot(task.getTimeSlot());
            CarePlanTaskCheckin checkin = checkinByTaskSlot.get(task.getId() + "|" + slot);
            CarePlanTodayTaskDto dto = toTodayTask(task, checkin);
            taskDtos.add(dto);
            if (checkin == null) {
                pending++;
            } else if (CarePlanCheckinStatusEnum.DONE.name().equals(checkin.getStatus())) {
                done++;
            } else if (CarePlanCheckinStatusEnum.SKIPPED.name().equals(checkin.getStatus())) {
                skipped++;
            } else {
                pending++;
            }
        }
        out.setTasks(taskDtos);
        out.setTotalTasks(taskDtos.size());
        out.setDoneTasks(done);
        out.setSkippedTasks(skipped);
        out.setPendingTasks(pending);
        return out;
    }

    @Transactional
    public CarePlanCheckinViewDto upsertByPatient(
            String tenantId, String peopleId, String taskId, CheckinCommand cmd) {
        CarePlanTask task = requireActiveTask(tenantId, peopleId, taskId);
        LocalDate today = LocalDate.now();
        LocalDate day = cmd.checkinDate() != null ? cmd.checkinDate() : today;
        if (day.isAfter(today) || day.isBefore(today.minusDays(1))) {
            throw new BusinessException("只能打卡今天或补打昨天的任务");
        }
        String slot = CarePlanDueSupport.resolveTimeSlot(
                StringUtils.hasText(cmd.timeSlot()) ? cmd.timeSlot() : task.getTimeSlot());
        String status = resolveStatus(cmd.status());

        CarePlanTaskCheckin existing = checkinMapper.findByTaskDateSlot(taskId, day, slot);
        CarePlanCheckinViewDto view;
        if (existing == null) {
            CarePlanTaskCheckin row = new CarePlanTaskCheckin();
            row.setTenantId(tenantId);
            row.setPeopleId(peopleId);
            row.setPlanId(task.getPlanId());
            row.setPlanVersionId(task.getPlanVersionId());
            row.setTaskId(taskId);
            row.setCheckinDate(day);
            row.setTimeSlot(slot);
            row.setStatus(status);
            row.setNote(trimNote(cmd.note()));
            row.setRecordedByPeopleId(peopleId);
            EntityMeta.onCreate(row);
            checkinMapper.insert(row);
            view = toView(row, task);
        } else {
            existing.setStatus(status);
            existing.setNote(trimNote(cmd.note()));
            existing.setRecordedByPeopleId(peopleId);
            existing.setRecordedByStaffId(null);
            EntityMeta.onUpdate(existing);
            checkinMapper.update(existing);
            view = toView(existing, task);
        }
        maybeClosePlanNudgeAfterCheckin(tenantId, peopleId, day, status);
        return view;
    }

    /**
     * 业务数据驱动的系统打卡（如饮食记录满三餐 → DIET_LOG 完成）。
     *
     * <p>{@code done=true} 且当日无打卡时写入 DONE；{@code done=false} 时只撤销本方法写入的系统打卡，
     * 不动患者/员工手动打卡。当日无生效任务或不在执行窗口时不做任何事。
     */
    @Transactional
    public void syncSystemCheckin(String tenantId, String peopleId, String taskCode, LocalDate day, boolean done) {
        syncSystemCheckin(tenantId, peopleId, taskCode, day, done, null);
    }

    /**
     * @param recordedByPeopleId 患者本人驱动的系统完成（如饮水达标）时传入，以便计入激励；饮食三餐同步仍传 null
     */
    @Transactional
    public void syncSystemCheckin(
            String tenantId,
            String peopleId,
            String taskCode,
            LocalDate day,
            boolean done,
            String recordedByPeopleId) {
        CarePlanTodayDto today = getPatientToday(tenantId, peopleId, day);
        applySystemCheckin(tenantId, peopleId, resolveDueTask(today, taskCode), day, done, recordedByPeopleId);
    }

    /** 监测类任务（血糖 / 血压）：当日有对应指标记录 → 系统完成；记录全删 → 撤销系统打卡。 */
    @Transactional
    public void syncMetricCheckin(
            String tenantId, String peopleId, String metricRef, LocalDate day, boolean done, String recordedByPeopleId) {
        CarePlanTodayDto today = getPatientToday(tenantId, peopleId, day);
        CarePlanTodayTaskDto due = today.getTasks() == null
                ? null
                : today.getTasks().stream()
                        .filter(t -> metricRef.equals(t.getMetricRef()))
                        .findFirst()
                        .orElse(null);
        applySystemCheckin(tenantId, peopleId, due, day, done, recordedByPeopleId);
    }

    private void applySystemCheckin(
            String tenantId,
            String peopleId,
            CarePlanTodayTaskDto due,
            LocalDate day,
            boolean done,
            String recordedByPeopleId) {
        if (due == null) {
            return;
        }
        CarePlanTask task = requireActiveTask(tenantId, peopleId, due.getId());
        String slot = CarePlanDueSupport.resolveTimeSlot(task.getTimeSlot());
        CarePlanTaskCheckin existing = checkinMapper.findByTaskDateSlot(task.getId(), day, slot);
        if (done) {
            if (existing != null) {
                // 误触跳过后又补上记录：把跳过改回完成，员工代打的不动
                if (CarePlanCheckinStatusEnum.SKIPPED.name().equals(existing.getStatus())
                        && existing.getRecordedByStaffId() == null) {
                    existing.setStatus(CarePlanCheckinStatusEnum.DONE.name());
                    existing.setNote(SYSTEM_CHECKIN_NOTE);
                    if (StringUtils.hasText(recordedByPeopleId)) {
                        existing.setRecordedByPeopleId(recordedByPeopleId);
                    }
                    EntityMeta.onUpdate(existing);
                    checkinMapper.update(existing);
                    maybeClosePlanNudgeAfterCheckin(tenantId, peopleId, day, existing.getStatus());
                }
                return;
            }
            CarePlanTaskCheckin row = new CarePlanTaskCheckin();
            row.setTenantId(tenantId);
            row.setPeopleId(peopleId);
            row.setPlanId(task.getPlanId());
            row.setPlanVersionId(task.getPlanVersionId());
            row.setTaskId(task.getId());
            row.setCheckinDate(day);
            row.setTimeSlot(slot);
            row.setStatus(CarePlanCheckinStatusEnum.DONE.name());
            row.setNote(SYSTEM_CHECKIN_NOTE);
            if (StringUtils.hasText(recordedByPeopleId)) {
                row.setRecordedByPeopleId(recordedByPeopleId);
            }
            EntityMeta.onCreate(row);
            checkinMapper.insert(row);
            maybeClosePlanNudgeAfterCheckin(tenantId, peopleId, day, row.getStatus());
            return;
        }
        if (existing != null
                && SYSTEM_CHECKIN_NOTE.equals(existing.getNote())
                && existing.getRecordedByStaffId() == null) {
            checkinMapper.deleteSystemCheckin(existing.getId(), SYSTEM_CHECKIN_NOTE);
        }
    }

    /**
     * 先按 taskCode 精确匹配；再按饮水/睡眠/心情/饮食等系统编码回落到类别，
     * 避免历史任务编码与稳定编码不一致时无法自动完成。
     */
    private void fillPrimaryAppeal(CarePlanTodayDto out, String tenantId, String peopleId) {
        PeopleHealthGoal goal = healthGoalMapper.findLatestByPeople(tenantId, peopleId);
        if (goal == null) {
            return;
        }
        out.setPrimaryAppealText(CarePlanPromptContextSupport.formatPrimaryAppealText(goal.getPrimaryAppeal()));
    }

    private static CarePlanTodayTaskDto resolveDueTask(CarePlanTodayDto today, String taskCode) {
        if (today == null || today.getTasks() == null || !StringUtils.hasText(taskCode)) {
            return null;
        }
        for (CarePlanTodayTaskDto t : today.getTasks()) {
            if (taskCode.equals(t.getTaskCode())) {
                return t;
            }
        }
        String category = categoryForSystemTaskCode(taskCode);
        if (category == null) {
            return null;
        }
        for (CarePlanTodayTaskDto t : today.getTasks()) {
            if (category.equalsIgnoreCase(t.getCategory())) {
                return t;
            }
        }
        return null;
    }

    private static String categoryForSystemTaskCode(String taskCode) {
        if (!StringUtils.hasText(taskCode)) {
            return null;
        }
        return switch (taskCode.trim().toUpperCase()) {
            case "WATER_LOG" -> "WATER";
            case "SLEEP_LOG" -> "SLEEP";
            case "MOOD_LOG" -> "MOOD";
            case "DIET_LOG" -> "DIET";
            default -> null;
        };
    }

    /** 当日应打任务已全部完成/跳过时，关闭过期的打卡跟进单。 */
    private void maybeClosePlanNudgeAfterCheckin(
            String tenantId, String peopleId, LocalDate day, String status) {
        if (!CarePlanCheckinStatusEnum.DONE.name().equals(status)
                && !CarePlanCheckinStatusEnum.SKIPPED.name().equals(status)) {
            return;
        }
        CarePlanTodayDto today = getPatientToday(tenantId, peopleId, day);
        if (today.getTotalTasks() <= 0 || today.getPendingTasks() > 0) {
            return;
        }
        WorkspaceTaskGenerator gen = workspaceTaskGenerator.getIfAvailable();
        if (gen == null) {
            return;
        }
        try {
            gen.onPlanDayCompletedByCheckin(tenantId, peopleId, day);
        } catch (Exception ex) {
            log.warn(
                    "auto-close PLAN_NUDGE after checkin failed tenant={} people={} day={}: {}",
                    tenantId,
                    peopleId,
                    day,
                    ex.getMessage());
        }
    }

    public CarePlanDailyCheckinSummaryDto getDailySummary(
            String tenantId, String orgId, String peopleId, LocalDate date) {
        archiveAccessService.assertStaffCanAccessPeople(tenantId, orgId, peopleId);
        LocalDate day = date != null ? date : LocalDate.now();
        CarePlanTodayDto today = getPatientToday(tenantId, peopleId, day);
        CarePlanDailyCheckinSummaryDto summary = new CarePlanDailyCheckinSummaryDto();
        summary.setDate(day);
        summary.setTotalTasks(today.getTotalTasks());
        summary.setDoneTasks(today.getDoneTasks());
        summary.setSkippedTasks(today.getSkippedTasks());
        summary.setPendingTasks(today.getPendingTasks());
        summary.setTasks(today.getTasks());
        int missed = 0;
        List<CarePlanCheckinViewDto> views = new ArrayList<>();
        Map<String, CarePlanTask> taskMap = new HashMap<>();
        for (CarePlanTask t : taskMapper.listActiveByPeople(tenantId, peopleId)) {
            taskMap.put(t.getId(), t);
        }
        for (CarePlanTaskCheckin row : checkinMapper.listByPeopleDate(tenantId, peopleId, day)) {
            CarePlanTask task = taskMap.get(row.getTaskId());
            if (task == null) {
                continue;
            }
            views.add(toView(row, task));
            if (CarePlanCheckinStatusEnum.MISSED.name().equals(row.getStatus())) {
                missed++;
            }
        }
        summary.setMissedTasks(missed);
        summary.setCheckins(views);
        return summary;
    }

    public List<CarePlanCheckinViewDto> listCheckins(
            String tenantId, String orgId, String peopleId, LocalDate from, LocalDate to) {
        archiveAccessService.assertStaffCanAccessPeople(tenantId, orgId, peopleId);
        List<CarePlanTaskCheckin> rows = checkinMapper.listByPeopleRange(tenantId, peopleId, from, to);
        Map<String, CarePlanTask> taskMap = new HashMap<>();
        for (CarePlanTask t : taskMapper.listActiveByPeople(tenantId, peopleId)) {
            taskMap.put(t.getId(), t);
        }
        List<CarePlanCheckinViewDto> out = new ArrayList<>();
        for (CarePlanTaskCheckin row : rows) {
            CarePlanTask task = taskMap.get(row.getTaskId());
            if (task != null) {
                out.add(toView(row, task));
            }
        }
        return out;
    }

    /** B 端：某历史/当前版本下的打卡记录（按该版本任务解析标题）。 */
    public List<CarePlanCheckinViewDto> listCheckinsByVersionForStaff(
            String tenantId, String orgId, String peopleId, String versionId, LocalDate from, LocalDate to) {
        archiveAccessService.assertStaffCanAccessPeople(tenantId, orgId, peopleId);
        return listCheckinsByVersion(tenantId, peopleId, versionId, from, to);
    }

    /** C 端：某历史/当前版本下的打卡记录。 */
    public List<CarePlanCheckinViewDto> listCheckinsByVersionForPatient(
            String tenantId, String peopleId, String versionId, LocalDate from, LocalDate to) {
        archiveAccessService.requirePeopleInTenant(tenantId, peopleId);
        return listCheckinsByVersion(tenantId, peopleId, versionId, from, to);
    }

    private List<CarePlanCheckinViewDto> listCheckinsByVersion(
            String tenantId, String peopleId, String versionId, LocalDate from, LocalDate to) {
        CarePlan plan = carePlanMapper.findByTenantAndPeople(tenantId, peopleId);
        if (plan == null) {
            throw new BusinessException("暂无管理方案");
        }
        CarePlanVersion version = versionMapper.findById(versionId);
        if (version == null || !plan.getId().equals(version.getPlanId())) {
            throw new BusinessException(404, "方案版本不存在");
        }
        Map<String, CarePlanTask> taskMap = new HashMap<>();
        for (CarePlanTask t : taskMapper.listByVersionId(versionId)) {
            taskMap.put(t.getId(), t);
        }
        List<CarePlanTaskCheckin> rows =
                checkinMapper.listByPeopleVersionRange(tenantId, peopleId, versionId, from, to);
        List<CarePlanCheckinViewDto> out = new ArrayList<>();
        for (CarePlanTaskCheckin row : rows) {
            CarePlanTask task = taskMap.get(row.getTaskId());
            if (task != null) {
                out.add(toView(row, task));
            }
        }
        return out;
    }

    private CarePlanTask requireActiveTask(String tenantId, String peopleId, String taskId) {
        CarePlanTask task = taskMapper.listActiveByPeople(tenantId, peopleId).stream()
                .filter(t -> taskId.equals(t.getId()))
                .findFirst()
                .orElse(null);
        if (task == null) {
            throw new BusinessException(404, "任务不存在或未在生效方案中");
        }
        return task;
    }

    private static Map<String, CarePlanTaskCheckin> indexCheckins(List<CarePlanTaskCheckin> checkins) {
        Map<String, CarePlanTaskCheckin> map = new HashMap<>();
        for (CarePlanTaskCheckin c : checkins) {
            map.put(c.getTaskId() + "|" + c.getTimeSlot(), c);
        }
        return map;
    }

    private static String resolveStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return CarePlanCheckinStatusEnum.DONE.name();
        }
        try {
            return CarePlanCheckinStatusEnum.valueOf(status.trim().toUpperCase()).name();
        } catch (IllegalArgumentException ex) {
            throw new BusinessException("无效的打卡状态");
        }
    }

    private static String trimNote(String note) {
        if (!StringUtils.hasText(note)) {
            return null;
        }
        String trimmed = note.trim();
        return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
    }

    private static CarePlanTodayTaskDto toTodayTask(CarePlanTask task, CarePlanTaskCheckin checkin) {
        CarePlanTodayTaskDto dto = new CarePlanTodayTaskDto();
        dto.setId(task.getId());
        dto.setTaskCode(task.getTaskCode());
        dto.setTitle(task.getTitle());
        // 旧 DIET 饮水任务展示为 WATER
        String category = task.getCategory();
        if (com.healix.core.water.support.WaterIntakeRules.looksLikeWaterTask(
                category, task.getTitle(), task.getTaskCode())) {
            category = com.healix.core.water.support.WaterIntakeRules.CATEGORY;
        }
        dto.setCategory(category);
        dto.setFrequency(task.getFrequency());
        dto.setTimeSlot(task.getTimeSlot());
        dto.setTargetMl(com.healix.core.water.support.WaterTaskTargetResolver.targetMlOf(task));
        dto.setMetricRef(MetricTaskRules.metricRefOfTask(task.getRelatedRef(), task.getTaskCode()));
        if (checkin != null) {
            dto.setCheckinStatus(checkin.getStatus());
            dto.setCheckinId(checkin.getId());
            dto.setNote(checkin.getNote());
        }
        return dto;
    }

    private static CarePlanCheckinViewDto toView(CarePlanTaskCheckin row, CarePlanTask task) {
        CarePlanCheckinViewDto dto = new CarePlanCheckinViewDto();
        dto.setId(row.getId());
        dto.setCheckinDate(row.getCheckinDate());
        dto.setPlanVersionId(row.getPlanVersionId());
        dto.setTaskId(row.getTaskId());
        dto.setTaskTitle(task.getTitle());
        dto.setTaskCategory(task.getCategory());
        dto.setTimeSlot(row.getTimeSlot());
        dto.setStatus(row.getStatus());
        dto.setNote(row.getNote());
        dto.setRecordedByPeopleId(row.getRecordedByPeopleId());
        dto.setRecordedByStaffId(row.getRecordedByStaffId());
        dto.setGmtCreated(row.getGmtCreated());
        return dto;
    }

    public record CheckinCommand(LocalDate checkinDate, String timeSlot, String status, String note) {}
}
