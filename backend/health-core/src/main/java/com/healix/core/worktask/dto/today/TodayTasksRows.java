package com.healix.core.worktask.dto.today;

import java.time.LocalDate;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.Setter;

/** 今日任务页查询行：只取展示所需列。 */
public final class TodayTasksRows {

    private TodayTasksRows() {}

    @Getter
    @Setter
    public static class Task {
        private String id;
        private String peopleId;
        private String taskType;
        private String bizKey;
        private String priority;
        private String title;
        private String summary;
        private String payloadJson;
        private String closeReason;
        private LocalDateTime dueAt;
        private LocalDateTime openedAt;
        private LocalDateTime doneAt;
    }

    @Getter
    @Setter
    public static class Followup {
        private String id;
        private String peopleId;
        private String workspaceTaskId;
        private String recordType;
        private String source;
        private String title;
        private String summary;
        private String contentJson;
        private LocalDateTime completedAt;
    }

    @Getter
    @Setter
    public static class ChatMessage {
        private String id;
        private String peopleId;
        private String content;
        private LocalDateTime gmtCreated;
    }

    @Getter
    @Setter
    public static class ChatThread {
        private String peopleId;
        private String careTeamName;
        private int staffUnreadCount;
        private String lastMessagePreview;
        private LocalDateTime lastMessageAt;
    }

    @Getter
    @Setter
    public static class Person {
        private String peopleId;
        private String displayName;
    }

    @Getter
    @Setter
    public static class Team {
        private String peopleId;
        private String teamId;
        private String teamName;
    }

    @Getter
    @Setter
    public static class Disease {
        private String peopleId;
        private String diseaseCode;
    }

    @Getter
    @Setter
    public static class DayCount {
        private LocalDate day;
        private int cnt;
    }

    @Getter
    @Setter
    public static class Text {
        private String id;
        private String content;
    }
}
