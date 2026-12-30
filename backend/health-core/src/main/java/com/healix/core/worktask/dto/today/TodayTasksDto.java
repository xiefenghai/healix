package com.healix.core.worktask.dto.today;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 今日任务页返回结构。 */
public final class TodayTasksDto {

    private TodayTasksDto() {}

    /**
     * 首屏：我的待办、公共池数量、近 7 天每日办结数（迷你趋势）。
     *
     * @param openCount 我的待办总数，可能大于 tasks 条数
     * @param doneWeek 近 7 天每日办结数，按日期升序，末位为今天
     */
    public record Board(
            LocalDate today,
            long openCount,
            long publicOpenCount,
            List<Integer> doneWeek,
            List<TaskItem> tasks) {}

    public record TaskItem(
            String id,
            String peopleId,
            String peopleName,
            List<String> diseaseLabels,
            String careTeamId,
            String careTeamName,
            String taskType,
            String taskTypeLabel,
            String category,
            String summary,
            String priority,
            LocalDateTime dueAt,
            LocalDateTime openedAt,
            String followupType,
            String followupId,
            boolean checkinFollowup,
            boolean intakeReview,
            String healthReportId) {}

    public record PublicPool(long total, List<TaskItem> tasks) {}

    /** 今日记录：kind 为 TASK / FOLLOWUP / CHAT。 */
    public record Activity(
            String id,
            String kind,
            String peopleId,
            String peopleName,
            String careTeamName,
            String taskType,
            String label,
            String category,
            String summary,
            String detail,
            LocalDateTime at,
            String taskId,
            String followupId,
            String healthReportId,
            int messageCount) {}

    public record ChatList(boolean hasTeam, int totalUnread, List<ChatItem> items) {}

    public record ChatItem(
            String peopleId,
            String peopleName,
            List<String> diseaseLabels,
            String careTeamName,
            int unreadCount,
            String lastMessagePreview,
            LocalDateTime lastMessageAt) {}

    public record TrendDay(LocalDate day, int opened, int done, int backlog) {}
}
