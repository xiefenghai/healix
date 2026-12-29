package com.healix.core.worktask.dto;

import lombok.Data;
import java.time.LocalDate;

@Data
public class TaskCompletionTrendDto {
    private String date;
    private int completedCount;

    public static TaskCompletionTrendDto of(LocalDate date, int count) {
        TaskCompletionTrendDto dto = new TaskCompletionTrendDto();
        dto.setDate(date.toString());
        dto.setCompletedCount(count);
        return dto;
    }
}
