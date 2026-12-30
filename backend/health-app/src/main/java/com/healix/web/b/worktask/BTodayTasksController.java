package com.healix.web.b.worktask;

import com.healix.common.result.ApiResult;
import com.healix.core.worktask.dto.today.TodayTasksDto;
import com.healix.core.worktask.service.TodayTasksService;
import com.healix.security.SecurityUtils;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/b/v1/workspace/today-tasks")
@RequiredArgsConstructor
public class BTodayTasksController {

    private final TodayTasksService todayTasksService;

    @GetMapping
    public ApiResult<TodayTasksDto.Board> board() {
        return ApiResult.ok(todayTasksService.board(SecurityUtils.requireCurrentOrgId()));
    }

    @GetMapping("/activities")
    public ApiResult<List<TodayTasksDto.Activity>> activities() {
        return ApiResult.ok(todayTasksService.activities(SecurityUtils.requireCurrentOrgId()));
    }

    @GetMapping("/chats")
    public ApiResult<TodayTasksDto.ChatList> chats() {
        return ApiResult.ok(todayTasksService.chats(SecurityUtils.requireCurrentOrgId()));
    }

    @GetMapping("/public-pool")
    public ApiResult<TodayTasksDto.PublicPool> publicPool() {
        return ApiResult.ok(todayTasksService.publicPool(SecurityUtils.requireCurrentOrgId()));
    }

    @GetMapping("/trend")
    public ApiResult<List<TodayTasksDto.TrendDay>> trend() {
        return ApiResult.ok(todayTasksService.trend(SecurityUtils.requireCurrentOrgId()));
    }
}
