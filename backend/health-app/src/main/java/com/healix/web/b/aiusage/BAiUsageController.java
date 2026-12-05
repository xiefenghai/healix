package com.healix.web.b.aiusage;

import com.healix.common.result.ApiResult;
import com.healix.obs.tenantusage.TenantAiUsageDtos.SummaryResponse;
import com.healix.obs.tenantusage.TenantAiUsageService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * B 端本租户 AI 使用分析（只读）。tenant_id 仅取自登录上下文，不接受请求参数覆盖。
 */
@Validated
@RestController
@RequestMapping("/api/b/v1/ai-usage")
@RequiredArgsConstructor
public class BAiUsageController {

    private final TenantAiUsageService usageService;

    /**
     * 本租户小时汇总总览（含趋势、Agent 分布、状态与耗时）。
     * 故意不声明 tenantId 请求参数，防止前端误传被当成查询依据。
     */
    @GetMapping("/summary")
    public ApiResult<SummaryResponse> summary(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(usageService.summary(from, to));
    }
}
