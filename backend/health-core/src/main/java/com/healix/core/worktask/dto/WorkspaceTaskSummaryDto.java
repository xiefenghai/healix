package com.healix.core.worktask.dto;

import lombok.Data;

@Data
public class WorkspaceTaskSummaryDto {
    private long publicOpenCount;
    private long mineOpenCount;
    private long doneTodayCount;
    /** 今日到期且尚未超期的 OPEN 任务数（公共池 + 我的） */
    private long dueTodayCount;
}
