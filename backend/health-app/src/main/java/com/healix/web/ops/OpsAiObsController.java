package com.healix.web.ops;

import com.healix.common.result.ApiResult;
import com.healix.obs.query.ObsOpsDtos.AgentAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.ModelAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.OverviewResponse;
import com.healix.obs.query.ObsOpsDtos.SecurityResponse;
import com.healix.obs.query.ObsOpsDtos.SettingsResponse;
import com.healix.obs.query.ObsOpsDtos.ToolAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.TraceDetailResponse;
import com.healix.obs.query.ObsOpsDtos.TraceListResponse;
import com.healix.obs.query.ObsOpsQueryService;
import com.healix.obs.stageio.StageIoQueryService;
import com.healix.obs.stageio.StageIoQueryService.StageDetail;
import com.healix.obs.stageio.StageIoQueryService.StageTimelineResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;

/**
 * Ops AI 链路观测只读 API。入口另校验 SUPER_ADMIN（不仅 ROLE_OPS）。
 */
@Validated
@RestController
@RequestMapping("/api/ops/v1/ai-obs")
@RequiredArgsConstructor
public class OpsAiObsController {

    private final ObsOpsQueryService queryService;
    private final StageIoQueryService stageIoQueryService;

    @GetMapping("/overview")
    public ApiResult<OverviewResponse> overview(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(queryService.overview(from, to));
    }

    @GetMapping("/traces")
    public ApiResult<TraceListResponse> traces(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @RequestParam(required = false) String traceId,
            @RequestParam(required = false) String tenantId,
            @RequestParam(required = false) String agentType,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) Boolean hasError,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResult.ok(queryService.traces(
                from, to, traceId, tenantId, agentType, status, hasError, page, pageSize));
    }

    @GetMapping("/traces/{traceId}")
    public ApiResult<TraceDetailResponse> traceDetail(@PathVariable String traceId) {
        return ApiResult.ok(queryService.traceDetail(traceId));
    }

    /** Patient Agent 节点真实 I/O 时间线（与 detailSampled 解耦）。 */
    @GetMapping("/traces/{traceId}/stages")
    public ApiResult<StageTimelineResponse> traceStages(@PathVariable String traceId) {
        return ApiResult.ok(stageIoQueryService.timeline(traceId));
    }

    @GetMapping("/traces/{traceId}/stages/{spanId}")
    public ApiResult<StageDetail> traceStageDetail(
            @PathVariable String traceId, @PathVariable String spanId) {
        return ApiResult.ok(stageIoQueryService.detail(traceId, spanId));
    }

    @GetMapping("/agents")
    public ApiResult<AgentAnalysisResponse> agents(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(queryService.agentAnalysis(from, to));
    }

    @GetMapping("/tools")
    public ApiResult<ToolAnalysisResponse> tools(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(queryService.toolAnalysis(from, to));
    }

    @GetMapping("/models")
    public ApiResult<ModelAnalysisResponse> models(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(queryService.modelAnalysis(from, to));
    }

    @GetMapping("/guards")
    public ApiResult<SecurityResponse> guards(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ApiResult.ok(queryService.security(from, to));
    }

    @GetMapping("/settings")
    public ApiResult<SettingsResponse> settings() {
        return ApiResult.ok(queryService.settings());
    }
}
