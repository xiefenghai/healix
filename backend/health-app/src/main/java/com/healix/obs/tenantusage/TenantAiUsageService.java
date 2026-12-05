package com.healix.obs.tenantusage;

import com.healix.common.context.RequestContext;
import com.healix.common.exception.BusinessException;
import com.healix.core.identity.enums.StaffRoleEnum;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.attribution.ObsTenantIds;
import com.healix.obs.query.ObsQueryLimits;
import com.healix.obs.tenantusage.JdbcTenantAiUsageRepository.HourlyAggregate;
import com.healix.obs.tenantusage.TenantAiUsageDtos.AgentBucket;
import com.healix.obs.tenantusage.TenantAiUsageDtos.HourlyPoint;
import com.healix.obs.tenantusage.TenantAiUsageDtos.SummaryResponse;
import com.healix.security.SecurityUtils;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/**
 * B 端本租户 AI 使用分析。tenant_id 仅来自已验证登录上下文；仅读 obs_trace_hourly。
 */
@Service
public class TenantAiUsageService {

    private static final long[] HIST_BOUNDS = {100, 300, 1000, 3000, 10000, 30000, 60000, Long.MAX_VALUE};

    private static final String NOTE =
            "仅统计当前登录租户在 obs_trace_hourly 的小时汇总；不含 Trace 明细、其他租户或配额数据。"
                    + " Token 为已知合计，不完整时不视为完整统计。时间窗最长 31 天。";

    private final ObservationWriteSupport writeSupport;

    public TenantAiUsageService(ObservationWriteSupport writeSupport) {
        this.writeSupport = writeSupport;
    }

    public SummaryResponse summary(LocalDateTime from, LocalDateTime to) {
        String tenantId = requireTenantAdminTenantId();
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_HOURLY_RANGE);
        if (!repoReady()) {
            return empty(from, to, "观测写入未就绪，暂无本租户小时汇总");
        }
        JdbcTenantAiUsageRepository repo = repo();
        HourlyAggregate h = repo.sum(tenantId, from, to);
        List<AgentBucket> agents = repo.agentBuckets(tenantId, from, to);
        List<HourlyPoint> trend = repo.hourlyTrend(tenantId, from, to);
        return toSummary(from, to, h, agents, trend);
    }

    /** 测试/内部：在已绑定上下文后按显式租户聚合（仍须与上下文租户一致）。 */
    SummaryResponse summaryForTenant(String tenantId, LocalDateTime from, LocalDateTime to) {
        String ctxTenant = requireTenantAdminTenantId();
        if (!ctxTenant.equals(tenantId)) {
            throw new BusinessException(403, "禁止跨租户查询");
        }
        ObsQueryLimits.requireRange(from, to, ObsQueryLimits.MAX_HOURLY_RANGE);
        if (!repoReady()) {
            return empty(from, to, "观测写入未就绪，暂无本租户小时汇总");
        }
        JdbcTenantAiUsageRepository repo = repo();
        return toSummary(from, to, repo.sum(tenantId, from, to), repo.agentBuckets(tenantId, from, to), repo.hourlyTrend(tenantId, from, to));
    }

    static SummaryResponse toSummary(
            LocalDateTime from,
            LocalDateTime to,
            HourlyAggregate h,
            List<AgentBucket> agents,
            List<HourlyPoint> trend) {
        Double successRate = h.requestCount() == 0 ? null : (double) h.successCount() / h.requestCount();
        Double avg = h.requestCount() == 0 ? null : (double) h.durationSumMs() / h.requestCount();
        Long p95 = approxP95(h.hist(), h.requestCount());
        boolean empty = h.requestCount() == 0;
        String note = empty ? NOTE + " 当前时间窗暂无数据。" : NOTE;
        return new SummaryResponse(
                note,
                from,
                to,
                h.requestCount(),
                h.successCount(),
                h.failedCount(),
                h.blockedCount(),
                h.degradedCount(),
                h.abortedCount(),
                successRate,
                avg,
                "近似 P95（小时直方图）",
                p95,
                nullIfZero(h.tokenPromptSum()),
                nullIfZero(h.tokenCompletionSum()),
                nullIfZero(h.tokenTotalSum()),
                h.tokenIncompleteCount(),
                h.tokenIncompleteCount() > 0,
                agents,
                trend,
                empty);
    }

    /**
     * 强制：TENANT_ADMIN + 上下文 tenant_id；忽略请求侧任何租户参数。
     * TENANT_UNAFFILIATED 拒绝。
     */
    static String requireTenantAdminTenantId() {
        RequestContext ctx = SecurityUtils.requireContext();
        if (ctx.getRoles() == null || !ctx.getRoles().contains(StaffRoleEnum.TENANT_ADMIN.name())) {
            throw new BusinessException(403, "需要租户管理员权限");
        }
        String tenantId = ctx.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            throw new BusinessException(401, "缺少租户上下文");
        }
        if (ObsTenantIds.UNAFFILIATED.equals(tenantId)) {
            throw new BusinessException(403, "无效租户上下文");
        }
        return tenantId;
    }

    private SummaryResponse empty(LocalDateTime from, LocalDateTime to, String extra) {
        return new SummaryResponse(
                NOTE + " " + extra,
                from,
                to,
                0,
                0,
                0,
                0,
                0,
                0,
                null,
                null,
                "近似 P95（小时直方图）",
                null,
                null,
                null,
                null,
                0,
                false,
                List.of(),
                List.of(),
                true);
    }

    private boolean repoReady() {
        return writeSupport.state() == ObservationWriteSupport.State.READY && writeSupport.dataSource().isPresent();
    }

    private JdbcTenantAiUsageRepository repo() {
        return new JdbcTenantAiUsageRepository(writeSupport.dataSource().orElseThrow());
    }

    private static Long nullIfZero(long v) {
        return v == 0L ? null : v;
    }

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
