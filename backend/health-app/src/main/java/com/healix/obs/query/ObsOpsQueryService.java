package com.healix.obs.query;

import com.healix.common.exception.BusinessException;
import com.healix.core.job.catalog.JobCatalog;
import com.healix.core.job.domain.SysJobDef;
import com.healix.core.job.mapper.SysJobDefMapper;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.ObsWriteCounters;
import com.healix.obs.query.JdbcObsOpsRepository.HeaderCallSums;
import com.healix.obs.query.JdbcObsOpsRepository.HourlyAggregate;
import com.healix.obs.query.ObsOpsDtos.AgentAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.ErrorItem;
import com.healix.obs.query.ObsOpsDtos.EventItem;
import com.healix.obs.query.ObsOpsDtos.MaintenanceJobStatus;
import com.healix.obs.query.ObsOpsDtos.ModelAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.OverviewResponse;
import com.healix.obs.query.ObsOpsDtos.SecurityResponse;
import com.healix.obs.query.ObsOpsDtos.SettingsResponse;
import com.healix.obs.query.ObsOpsDtos.SpanItem;
import com.healix.obs.query.ObsOpsDtos.ToolAnalysisResponse;
import com.healix.obs.query.ObsOpsDtos.TraceDetailResponse;
import com.healix.obs.query.ObsOpsDtos.TraceListItem;
import com.healix.obs.query.ObsOpsDtos.TraceListResponse;
import com.healix.obs.sidecar.ObservationRuntime;
import com.healix.security.OpsSecurity;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class ObsOpsQueryService {

    private static final long[] HIST_BOUNDS = {100, 300, 1000, 3000, 10000, 30000, 60000, Long.MAX_VALUE};

    private final ObservationProperties properties;
    private final ObservationWriteSupport writeSupport;
    private final ObservationRuntime runtime;
    private final SysJobDefMapper jobDefMapper;

    public ObsOpsQueryService(
            ObservationProperties properties,
            ObservationWriteSupport writeSupport,
            ObservationRuntime runtime,
            SysJobDefMapper jobDefMapper) {
        this.properties = properties;
        this.writeSupport = writeSupport;
        this.runtime = runtime;
        this.jobDefMapper = jobDefMapper;
    }

    public OverviewResponse overview(LocalDateTime from, LocalDateTime to) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_HOURLY_RANGE);
        if (!repoReady()) {
            return emptyOverview(from, to);
        }
        JdbcObsOpsRepository repo = repo();
        HourlyAggregate h = repo.sumHourly(from, to);
        HeaderCallSums calls = repo.sumHeaderCalls(from, to);
        long processDropped = processDroppedCore();
        Double successRate = h.requestCount() == 0 ? null : (double) h.successCount() / h.requestCount();
        Double avg = h.requestCount() == 0 ? null : (double) h.durationSumMs() / h.requestCount();
        Long p95 = approxP95(h.hist(), h.requestCount());
        boolean tokenPartial = h.tokenIncompleteCount() > 0;
        String note = h.requestCount() == 0
                ? "窗口内无小时汇总数据（采集未产生写入或时间窗外）"
                : "指标来自 obs_trace_hourly 全量头汇总；非明细采样";
        if (processDropped > 0) {
            note = note + "；本进程有核心丢弃（dropped_core），数字可能偏少";
        }
        return new OverviewResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                note,
                from,
                to,
                repo.latestTraceStart().orElse(null),
                h.requestCount(),
                h.successCount(),
                h.failedCount(),
                h.blockedCount(),
                h.degradedCount(),
                h.abortedCount(),
                successRate,
                avg,
                "近似 P95",
                p95,
                calls.modelCallCount(),
                calls.toolCallCount(),
                nullIfZero(h.tokenPromptSum()),
                nullIfZero(h.tokenCompletionSum()),
                nullIfZero(h.tokenTotalSum()),
                h.tokenIncompleteCount(),
                tokenPartial,
                processDropped > 0,
                processDropped,
                repo.agentBuckets(from, to),
                repo.hourlyTrend(from, to));
    }

    public TraceListResponse traces(
            LocalDateTime from,
            LocalDateTime to,
            String traceId,
            String tenantId,
            String agentType,
            String status,
            Boolean hasError,
            int page,
            int pageSize) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_TRACE_RANGE);
        page = ObsQueryLimits.clampPage(page);
        pageSize = ObsQueryLimits.clampPageSize(pageSize);
        if (!repoReady()) {
            return new TraceListResponse(
                    properties.isEnabled(), writeSupport.state().name(), from, to, 0, page, pageSize, List.of());
        }
        JdbcObsOpsRepository repo = repo();
        long total = repo.countTraces(from, to, traceId, tenantId, agentType, status, hasError);
        int offset = (page - 1) * pageSize;
        List<TraceListItem> items =
                repo.listTraces(from, to, traceId, tenantId, agentType, status, hasError, offset, pageSize);
        return new TraceListResponse(
                properties.isEnabled(), writeSupport.state().name(), from, to, total, page, pageSize, items);
    }

    public TraceDetailResponse traceDetail(String traceId) {
        OpsSecurity.requireSuperAdmin();
        if (traceId == null || traceId.isBlank()) {
            throw new BusinessException(400, "traceId 必填");
        }
        if (!repoReady()) {
            throw new BusinessException(404, "观测采集未就绪或 Trace 不存在");
        }
        JdbcObsOpsRepository repo = repo();
        TraceListItem header = repo.findTraceById(traceId.trim())
                .orElseThrow(() -> new BusinessException(404, "Trace 不存在或已过保留期"));
        if (!header.detailSampled()) {
            return new TraceDetailResponse(
                    properties.isEnabled(),
                    writeSupport.state().name(),
                    header,
                    "详细链路未采样",
                    false,
                    false,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of());
        }
        List<SpanItem> spans = repo.listSpans(header.startTime(), header.traceId());
        boolean tree = spans.stream().anyMatch(s -> s.parentSpanId() != null && !s.parentSpanId().isBlank());
        return new TraceDetailResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                header,
                tree ? null : "Span 无可靠父子关系，以下为平铺列表（不伪造树）",
                true,
                tree,
                spans,
                repo.listModels(header.startTime(), header.traceId()),
                repo.listTools(header.startTime(), header.traceId()),
                repo.listEvents(header.startTime(), header.traceId()),
                repo.listErrors(header.startTime(), header.traceId()));
    }

    public AgentAnalysisResponse agentAnalysis(LocalDateTime from, LocalDateTime to) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_HOURLY_RANGE);
        if (!repoReady()) {
            return new AgentAnalysisResponse(
                    properties.isEnabled(),
                    writeSupport.state().name(),
                    disabledNote(),
                    from,
                    to,
                    List.of(),
                    List.of());
        }
        JdbcObsOpsRepository repo = repo();
        return new AgentAnalysisResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                "按 Agent 聚合来自 obs_trace_hourly 全量计数",
                from,
                to,
                repo.agentBuckets(from, to),
                repo.hourlyTrend(from, to));
    }

    public ToolAnalysisResponse toolAnalysis(LocalDateTime from, LocalDateTime to) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_TRACE_RANGE);
        if (!repoReady()) {
            return new ToolAnalysisResponse(
                    properties.isEnabled(),
                    writeSupport.state().name(),
                    disabledNote(),
                    null,
                    from,
                    to,
                    0,
                    List.of());
        }
        JdbcObsOpsRepository repo = repo();
        long headerSum = repo.sumHeaderCalls(from, to).toolCallCount();
        return new ToolAnalysisResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                "头表 tool_call_count 合计为全量调用次数",
                "按 Tool 拆解来自 obs_tool_call 明细：非成功全量保留，成功仅采样 Trace；明细行数≠全量调用",
                from,
                to,
                headerSum,
                repo.toolAgg(from, to));
    }

    public ModelAnalysisResponse modelAnalysis(LocalDateTime from, LocalDateTime to) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_TRACE_RANGE);
        if (!repoReady()) {
            return new ModelAnalysisResponse(
                    properties.isEnabled(),
                    writeSupport.state().name(),
                    disabledNote(),
                    null,
                    from,
                    to,
                    0,
                    null,
                    null,
                    null,
                    0,
                    false,
                    List.of());
        }
        JdbcObsOpsRepository repo = repo();
        HourlyAggregate h = repo.sumHourly(from, to);
        long headerSum = repo.sumHeaderCalls(from, to).modelCallCount();
        return new ModelAnalysisResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                "头表 model_call_count 与小时 Token 为全量口径；不把 null Token 当 0",
                "按模型拆解来自 obs_model_call 明细（受采样影响）；Token 未知保持空",
                from,
                to,
                headerSum,
                nullIfZero(h.tokenPromptSum()),
                nullIfZero(h.tokenCompletionSum()),
                nullIfZero(h.tokenTotalSum()),
                h.tokenIncompleteCount(),
                h.tokenIncompleteCount() > 0,
                repo.modelAgg(from, to));
    }

    public SecurityResponse security(LocalDateTime from, LocalDateTime to) {
        OpsSecurity.requireSuperAdmin();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_TRACE_RANGE);
        String coverage =
                "仅展示已写入的 SECURITY_BLOCK / PERMISSION_DENY 事件与错误明细。"
                        + " Guard / INPUT_GUARD 生产事件尚未接入 Harness，本页不虚构拦截记录。"
                        + " P13 / GROUNDING_FALLBACK 当前生产不产生。";
        if (!repoReady()) {
            return new SecurityResponse(
                    properties.isEnabled(),
                    writeSupport.state().name(),
                    coverage,
                    from,
                    to,
                    List.of(),
                    List.of());
        }
        JdbcObsOpsRepository repo = repo();
        List<EventItem> events = repo.securityEvents(from, to);
        List<ErrorItem> errors = repo.technicalErrors(from, to);
        return new SecurityResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                coverage,
                from,
                to,
                events,
                errors);
    }

    public SettingsResponse settings() {
        OpsSecurity.requireSuperAdmin();
        Map<String, Object> write = new LinkedHashMap<>();
        ObsWriteCounters c = writeSupport.counters();
        write.put("writeFail", c.writeFail());
        write.put("attributionConflict", c.attributionConflict());
        write.put("detailShutdownDiscarded", c.detailShutdownDiscarded());

        Map<String, Object> kernel = new LinkedHashMap<>();
        runtime.pipeline().ifPresent(p -> {
            var k = p.kernel().counters();
            kernel.put("queueDroppedCore", k.queueDroppedCore());
            kernel.put("queueDroppedSample", k.queueDroppedSample());
            kernel.put("queueDroppedKeep", k.queueDroppedKeep());
            kernel.put("withoutHeaderCoreDropped", k.withoutHeaderCoreDropped());
            kernel.put("withoutHeaderTxnFailed", k.withoutHeaderTxnFailed());
            kernel.put("stagingOverflow", k.stagingOverflow());
            kernel.put("headerWaitTimeout", k.headerWaitTimeout());
            kernel.put("lateAfterWindow", k.lateAfterWindow());
            kernel.put("stateMapFull", k.stateMapFull());
            kernel.put("shutdown", k.shutdown());
            kernel.put("coreQueueDepth", p.kernel().coreQueueDepth());
            kernel.put("sampleQueueDepth", p.kernel().sampleQueueDepth());
            kernel.put("keepQueueDepth", p.kernel().keepQueueDepth());
            kernel.put("stagingCount", p.kernel().stagingCount());
        });

        List<MaintenanceJobStatus> jobs = List.of(
                jobStatus(JobCatalog.OBS_PARTITION_ENSURE, "观测分区创建"),
                jobStatus(JobCatalog.OBS_PARTITION_PURGE, "观测分区清理"));

        String note = "本页只读。不提供启用清理任务或修改生产配置的入口。";
        return new SettingsResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                writeSupport.degradeReason().orElse(null),
                writeSupport.poolCreated(),
                write,
                kernel,
                jobs,
                note);
    }

    private MaintenanceJobStatus jobStatus(String code, String fallbackName) {
        SysJobDef def = jobDefMapper.findByJobCode(code);
        if (def == null) {
            return new MaintenanceJobStatus(code, fallbackName, false, null, "尚未入库（默认关闭）", null, null);
        }
        return new MaintenanceJobStatus(
                def.getJobCode(),
                def.getDisplayName(),
                def.getEnabled() != null && def.getEnabled() == 1,
                def.getLastStatus(),
                def.getLastMessage(),
                def.getLastFireAt(),
                def.getNextFireAt());
    }

    private OverviewResponse emptyOverview(LocalDateTime from, LocalDateTime to) {
        String note = properties.isEnabled()
                ? "观测写入未就绪：" + writeSupport.degradeReason().orElse(writeSupport.state().name())
                : "待建设 / 观测采集尚未启用";
        return new OverviewResponse(
                properties.isEnabled(),
                writeSupport.state().name(),
                note,
                from,
                to,
                null,
                0,
                0,
                0,
                0,
                0,
                0,
                null,
                null,
                "近似 P95",
                null,
                0,
                0,
                null,
                null,
                null,
                0,
                false,
                false,
                processDroppedCore(),
                List.of(),
                List.of());
    }

    private boolean repoReady() {
        return writeSupport.state() == ObservationWriteSupport.State.READY && writeSupport.dataSource().isPresent();
    }

    private JdbcObsOpsRepository repo() {
        return new JdbcObsOpsRepository(writeSupport.dataSource().orElseThrow());
    }

    private long processDroppedCore() {
        return runtime
                .pipeline()
                .map(p -> p.kernel().counters().queueDroppedCore()
                        + p.kernel().counters().withoutHeaderCoreDropped())
                .orElse(0L);
    }

    private static String disabledNote() {
        return "待建设 / 观测采集尚未启用或写入未就绪";
    }

    private static Long nullIfZero(long v) {
        return v == 0L ? null : v;
    }

    /** 直方图累计达 95% 的桶上界；无请求返回 null。 */
    static Long approxP95(long[] hist, long requestCount) {
        if (requestCount <= 0 || hist == null || hist.length == 0) {
            return null;
        }
        long target = (long) Math.ceil(requestCount * 0.95);
        long cum = 0;
        for (int i = 0; i < hist.length; i++) {
            cum += hist[i];
            if (cum >= target) {
                long bound = HIST_BOUNDS[Math.min(i, HIST_BOUNDS.length - 1)];
                return bound == Long.MAX_VALUE ? 60000L : bound;
            }
        }
        return 60000L;
    }
}
