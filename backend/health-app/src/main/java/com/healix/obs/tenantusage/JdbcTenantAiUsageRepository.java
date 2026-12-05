package com.healix.obs.tenantusage;

import com.healix.obs.tenantusage.TenantAiUsageDtos.AgentBucket;
import com.healix.obs.tenantusage.TenantAiUsageDtos.HourlyPoint;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 租户 AI 使用只读查询。仅访问 obs_trace_hourly，SQL 强制 tenant_id = ?。
 */
public final class JdbcTenantAiUsageRepository {

    private final DataSource dataSource;

    public JdbcTenantAiUsageRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    public HourlyAggregate sum(String tenantId, LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT
                  COALESCE(SUM(request_count),0),
                  COALESCE(SUM(success_count),0),
                  COALESCE(SUM(failed_count),0),
                  COALESCE(SUM(blocked_count),0),
                  COALESCE(SUM(degraded_count),0),
                  COALESCE(SUM(aborted_count),0),
                  COALESCE(SUM(duration_sum_ms),0),
                  COALESCE(SUM(token_prompt_sum),0),
                  COALESCE(SUM(token_completion_sum),0),
                  COALESCE(SUM(token_total_sum),0),
                  COALESCE(SUM(token_incomplete_count),0),
                  COALESCE(SUM(hist_le_100),0),
                  COALESCE(SUM(hist_le_300),0),
                  COALESCE(SUM(hist_le_1000),0),
                  COALESCE(SUM(hist_le_3000),0),
                  COALESCE(SUM(hist_le_10000),0),
                  COALESCE(SUM(hist_le_30000),0),
                  COALESCE(SUM(hist_le_60000),0),
                  COALESCE(SUM(hist_gt_60000),0)
                FROM obs_trace_hourly
                WHERE bucket_start >= ? AND bucket_start < ?
                  AND tenant_id = ?
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            ps.setString(3, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new HourlyAggregate(
                        rs.getLong(1),
                        rs.getLong(2),
                        rs.getLong(3),
                        rs.getLong(4),
                        rs.getLong(5),
                        rs.getLong(6),
                        rs.getLong(7),
                        rs.getLong(8),
                        rs.getLong(9),
                        rs.getLong(10),
                        rs.getLong(11),
                        new long[] {
                            rs.getLong(12),
                            rs.getLong(13),
                            rs.getLong(14),
                            rs.getLong(15),
                            rs.getLong(16),
                            rs.getLong(17),
                            rs.getLong(18),
                            rs.getLong(19)
                        });
            }
        } catch (SQLException ex) {
            throw new TenantAiUsageQueryException("tenant hourly aggregate failed", ex);
        }
    }

    public List<AgentBucket> agentBuckets(String tenantId, LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT agent_type,
                       COALESCE(SUM(request_count),0),
                       COALESCE(SUM(success_count),0),
                       COALESCE(SUM(failed_count),0),
                       COALESCE(SUM(blocked_count),0),
                       COALESCE(SUM(degraded_count),0),
                       COALESCE(SUM(aborted_count),0)
                FROM obs_trace_hourly
                WHERE bucket_start >= ? AND bucket_start < ?
                  AND tenant_id = ?
                GROUP BY agent_type
                ORDER BY agent_type
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            bindTenantRange(ps, from, to, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                List<AgentBucket> out = new ArrayList<>();
                while (rs.next()) {
                    long req = rs.getLong(2);
                    long ok = rs.getLong(3);
                    Double rate = req == 0 ? null : (double) ok / req;
                    out.add(new AgentBucket(
                            rs.getString(1),
                            req,
                            ok,
                            rs.getLong(4),
                            rs.getLong(5),
                            rs.getLong(6),
                            rs.getLong(7),
                            rate));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new TenantAiUsageQueryException("tenant agent buckets failed", ex);
        }
    }

    public List<HourlyPoint> hourlyTrend(String tenantId, LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT bucket_start,
                       COALESCE(SUM(request_count),0),
                       COALESCE(SUM(success_count),0),
                       COALESCE(SUM(failed_count),0),
                       COALESCE(SUM(blocked_count),0),
                       COALESCE(SUM(degraded_count),0),
                       COALESCE(SUM(aborted_count),0)
                FROM obs_trace_hourly
                WHERE bucket_start >= ? AND bucket_start < ?
                  AND tenant_id = ?
                GROUP BY bucket_start
                ORDER BY bucket_start
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            bindTenantRange(ps, from, to, tenantId);
            try (ResultSet rs = ps.executeQuery()) {
                List<HourlyPoint> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new HourlyPoint(
                            rs.getTimestamp(1).toLocalDateTime(),
                            rs.getLong(2),
                            rs.getLong(3),
                            rs.getLong(4),
                            rs.getLong(5),
                            rs.getLong(6),
                            rs.getLong(7)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new TenantAiUsageQueryException("tenant hourly trend failed", ex);
        }
    }

    private static void bindTenantRange(
            PreparedStatement ps, LocalDateTime from, LocalDateTime to, String tenantId) throws SQLException {
        ps.setTimestamp(1, Timestamp.valueOf(from));
        ps.setTimestamp(2, Timestamp.valueOf(to));
        ps.setString(3, tenantId);
    }

    public record HourlyAggregate(
            long requestCount,
            long successCount,
            long failedCount,
            long blockedCount,
            long degradedCount,
            long abortedCount,
            long durationSumMs,
            long tokenPromptSum,
            long tokenCompletionSum,
            long tokenTotalSum,
            long tokenIncompleteCount,
            long[] hist) {}

    public static final class TenantAiUsageQueryException extends RuntimeException {
        public TenantAiUsageQueryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
