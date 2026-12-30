package com.healix.agent.gateway;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.util.StringUtils;

/**
 * B 端健管智能体回复附带的可点击动作。
 *
 * <p>{@code path} 含义随 {@code type} 变化：
 * <ul>
 *   <li>{@code OPEN_SHEET}：抽屉 mode（archive / followups / care-plan / …）
 *   <li>{@code NAVIGATE}：路由 path
 *   <li>{@code CALL_API}：API 键（NUDGE / NUDGE_BATCH / CREATE_FOLLOWUP / PUBLISH_REPORT / PUBLISH_CARE_PLAN /
 *       SEND_CARE_CHAT / CLAIM_TASK / COMPLETE_TASK / ACK_TASK / CREATE_ARCHIVE / CHANGE_CARE_TEAM），点击后调现有 B API 并回执
 *   <li>{@code TRIGGER_CAPABILITY}：会话内能力码（CARE_PLAN / REPORT_SUMMARY / CREATE_ARCHIVE /
 *       CHAT_EXTRACT / GENERAL_CHAT 等），点击后自动发带 hint 的消息；意图澄清卡也用此类型
 * </ul>
 */
public record AgentAction(
        String type, String label, String path, String peopleId, Map<String, Object> payload) {

    public static AgentAction navigate(String label, String path) {
        return new AgentAction("NAVIGATE", label, path, null, null);
    }

    public static AgentAction navigate(String label, String path, String peopleId) {
        return new AgentAction("NAVIGATE", label, path, peopleId, null);
    }

    public static AgentAction navigate(String label, String path, Map<String, Object> payload) {
        return new AgentAction("NAVIGATE", label, path, null, payload);
    }

    /** 打开驾驶舱「创建健管组」抽屉；suggestedName 非空时预填组名。 */
    public static AgentAction createCareTeam(String label, String suggestedName) {
        if (StringUtils.hasText(suggestedName)) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("name", suggestedName.trim());
            return navigate(label, "create-care-team", payload);
        }
        return navigate(label, "create-care-team");
    }

    /** 打开驾驶舱「建档」抽屉；draft 非空字段会预填到表单。 */
    public static AgentAction openCreateArchive(String label, Map<String, Object> draft) {
        if (draft != null && !draft.isEmpty()) {
            return navigate(label, "create-archive", draft);
        }
        return navigate(label, "create-archive");
    }

    /** 打开驾驶舱「未分组批量处理台」抽屉（勾选 + AI 建议 + 一键分配）。 */
    public static AgentAction openUnassignedWorkbench(String label) {
        return openUnassignedWorkbench(label, false);
    }

    /**
     * @param disabled true 时前端置灰不可点（未建组防呆），并带 disabledReason 作 Tooltip。
     */
    public static AgentAction openUnassignedWorkbench(String label, boolean disabled) {
        String text = StringUtils.hasText(label) ? label.trim() : "打开批量分配面板";
        if (!disabled) {
            return navigate(text, "unassigned-workbench");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("disabled", true);
        payload.put("disabledReason", "请先创建至少一个健管组");
        return navigate(text, "unassigned-workbench", payload);
    }

    /** 切入患者后打开「单据录入」上传（驾驶舱 NAVIGATE ocr-upload）。 */
    public static AgentAction ocrUpload(String label, String peopleId) {
        return navigate(label, "ocr-upload", peopleId);
    }

    public static AgentAction focusPatient(String label, String peopleId) {
        return focusPatient(label, peopleId, true);
    }

    /** @param autoAsk false 时仅切焦点，不自动追问下一步建议（建档成功场景） */
    public static AgentAction focusPatient(String label, String peopleId, boolean autoAsk) {
        if (autoAsk) {
            return new AgentAction("FOCUS_PATIENT", label, null, peopleId, null);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("autoAsk", false);
        return new AgentAction("FOCUS_PATIENT", label, null, peopleId, payload);
    }

    /** 确认建档 / 挂接已有档案（payload 对齐 POST /patients/archives）。 */
    public static AgentAction createArchive(String label, Map<String, Object> payload) {
        return callApi(label, "CREATE_ARCHIVE", null, payload);
    }

    /** 将患者变更到指定健管组（payload.careTeamId）。 */
    public static AgentAction changeCareTeam(String label, String peopleId, String careTeamId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("careTeamId", careTeamId);
        return callApi(label, "CHANGE_CARE_TEAM", peopleId, payload);
    }

    public static AgentAction refresh(String label) {
        return new AgentAction("REFRESH", label, null, null, null);
    }

    public static AgentAction openSheet(String label, String mode, String peopleId) {
        return openSheet(label, mode, peopleId, null);
    }

    public static AgentAction openSheet(
            String label, String mode, String peopleId, Map<String, Object> payload) {
        return new AgentAction("OPEN_SHEET", label, mode, peopleId, payload);
    }

    /** 气泡内直接调现有 B API（人点确认后执行，非自动写库）。 */
    public static AgentAction callApi(
            String label, String apiKey, String peopleId, Map<String, Object> payload) {
        return new AgentAction("CALL_API", label, apiKey, peopleId, payload);
    }

    public static AgentAction nudgePatient(String label, String peopleId) {
        return callApi(label, "NUDGE", peopleId, null);
    }

    /** 机构会话里一次提醒多位患者（逐个调单人提醒接口）。 */
    public static AgentAction nudgeBatch(String label, List<String> peopleIds) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("peopleIds", List.copyOf(peopleIds));
        return callApi(label, "NUDGE_BATCH", null, payload);
    }

    public static AgentAction createFollowupTask(String label, String peopleId, String followupType) {
        return createFollowupTask(label, peopleId, followupType, null);
    }

    /** @param draftContent 可选：写入随访指导建议草稿（summary/content.guidance） */
    public static AgentAction createFollowupTask(
            String label, String peopleId, String followupType, String draftContent) {
        return createFollowupTask(label, peopleId, followupType, draftContent, null);
    }

    /** @param plannedAt 可选：计划随访时间，随访待办以此为截止 */
    public static AgentAction createFollowupTask(
            String label, String peopleId, String followupType, String draftContent, LocalDateTime plannedAt) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (plannedAt != null) {
            payload.put("plannedAt", plannedAt.withSecond(0).withNano(0).toString());
        }
        // followupType = FollowupType（ROUTINE/…），不是 record_type 的 PERIODIC
        payload.put("followupType", StringUtils.hasText(followupType) ? followupType : "ROUTINE");
        payload.put("createTask", true);
        payload.put("completeNow", false);
        if (StringUtils.hasText(draftContent)) {
            payload.put("draftContent", draftContent.trim());
        }
        return callApi(label, "CREATE_FOLLOWUP", peopleId, payload);
    }

    /** 确认发布管理报告（需已有 DRAFT + 点评文案）。 */
    public static AgentAction publishReport(
            String label,
            String peopleId,
            String reportId,
            String staffComment,
            String nextFocus,
            String quarterAdvice) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reportId", reportId);
        if (StringUtils.hasText(staffComment)) {
            payload.put("staffComment", staffComment.trim());
        }
        if (StringUtils.hasText(nextFocus)) {
            payload.put("nextFocus", nextFocus.trim());
        }
        if (StringUtils.hasText(quarterAdvice)) {
            payload.put("quarterAdvice", quarterAdvice.trim());
        }
        return callApi(label, "PUBLISH_REPORT", peopleId, payload);
    }

    /** 确认发布管理方案草稿。 */
    public static AgentAction publishCarePlan(String label, String peopleId) {
        return callApi(label, "PUBLISH_CARE_PLAN", peopleId, null);
    }

    /** 将沟通草稿直接发到 CareChat（需患者已绑 C）。 */
    public static AgentAction sendCareChat(String label, String peopleId, String draftContent) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (StringUtils.hasText(draftContent)) {
            payload.put("draftContent", draftContent.trim());
        }
        return callApi(label, "SEND_CARE_CHAT", peopleId, payload);
    }

    /** 领取工作台 OPEN 任务。 */
    public static AgentAction claimTask(String label, String peopleId, String taskId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        return callApi(label, "CLAIM_TASK", peopleId, payload);
    }

    /**
     * 确认办结工作台 OPEN 任务（人点按钮后执行；表单类任务带最小默认字段）。
     *
     * @param taskType METRIC_ALERT / FOLLOW_UP 等
     */
    public static AgentAction completeTask(
            String label, String peopleId, String taskId, String taskType, String summary) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("taskId", taskId);
        if (StringUtils.hasText(taskType)) {
            payload.put("taskType", taskType.trim());
        }
        if (StringUtils.hasText(summary)) {
            payload.put("summary", summary.trim());
        }
        return callApi(label, "COMPLETE_TASK", peopleId, payload);
    }

    public static Map<String, Object> draftPayload(String draftContent, boolean openCreate) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (draftContent != null && !draftContent.isBlank()) {
            map.put("draftContent", draftContent.trim());
        }
        if (openCreate) {
            map.put("openCreate", true);
        }
        return map.isEmpty() ? null : map;
    }

    /** 打开报告审阅抽屉，并带上 AI 点评预填（不落库，人确认后发布）。 */
    public static AgentAction openReportReview(
            String label,
            String peopleId,
            String reportId,
            String staffComment,
            String nextFocus,
            String quarterAdvice) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reportId", reportId);
        payload.put("openReview", true);
        if (StringUtils.hasText(staffComment)) {
            payload.put("staffComment", staffComment.trim());
        }
        if (StringUtils.hasText(nextFocus)) {
            payload.put("nextFocus", nextFocus.trim());
        }
        if (StringUtils.hasText(quarterAdvice)) {
            payload.put("quarterAdvice", quarterAdvice.trim());
        }
        return openSheet(label, "reports", peopleId, payload);
    }

    /** 驾驶舱左侧切换 Tab（urgent / watch / mine）。 */
    public static AgentAction setCockpitTab(String label, String tab) {
        return new AgentAction("SET_COCKPIT_TAB", label, tab, null, null);
    }

    /**
     * 触发会话内能力（如 CARE_PLAN / REPORT_SUMMARY），前端点按后自动发一条带 capabilityHint 的消息。
     */
    public static AgentAction triggerCapability(String label, String capability, String peopleId) {
        return new AgentAction("TRIGGER_CAPABILITY", label, capability, peopleId, null);
    }
}
