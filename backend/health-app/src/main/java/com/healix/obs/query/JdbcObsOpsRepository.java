package com.healix.obs.query;

import com.healix.obs.query.ObsOpsDtos.AgentTypeBucket;
import com.healix.obs.query.ObsOpsDtos.ErrorItem;
import com.healix.obs.query.ObsOpsDtos.EventItem;
import com.healix.obs.query.ObsOpsDtos.HourlyPoint;
import com.healix.obs.query.ObsOpsDtos.ModelAgg;
import com.healix.obs.query.ObsOpsDtos.ModelItem;
import com.healix.obs.query.ObsOpsDtos.SpanItem;
import com.healix.obs.query.ObsOpsDtos.ToolAgg;
import com.healix.obs.query.ObsOpsDtos.ToolItem;
import com.healix.obs.query.ObsOpsDtos.TraceListItem;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** 观测库只读 JDBC。使用独立观测 DataSource，不走业务 SqlSession。 */
public final class JdbcObsOpsRepository {

    private final DataSource dataSource;

    public JdbcObsOpsRepository(DataSource dataSource) {
        this.dataSource = Objects.requireNonNull(dataSource);
    }

    public HourlyAggregate sumHourly(LocalDateTime from, LocalDateTime to) {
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
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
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
            throw new ObsQueryException("hourly aggregate failed", ex);
        }
    }

    public List<AgentTypeBucket> agentBuckets(LocalDateTime from, LocalDateTime to) {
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
                GROUP BY agent_type
                ORDER BY agent_type
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<AgentTypeBucket> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new AgentTypeBucket(
                            rs.getString(1),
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
            throw new ObsQueryException("agent buckets failed", ex);
        }
    }

    public List<HourlyPoint> hourlyTrend(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT bucket_start,
                       COALESCE(SUM(request_count),0),
                       COALESCE(SUM(success_count),0),
                       COALESCE(SUM(failed_count),0),
                       COALESCE(SUM(aborted_count),0)
                FROM obs_trace_hourly
                WHERE bucket_start >= ? AND bucket_start < ?
                GROUP BY bucket_start
                ORDER BY bucket_start
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<HourlyPoint> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new HourlyPoint(
                            rs.getTimestamp(1).toLocalDateTime(),
                            rs.getLong(2),
                            rs.getLong(3),
                            rs.getLong(4),
                            rs.getLong(5)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("hourly trend failed", ex);
        }
    }

    public HeaderCallSums sumHeaderCalls(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT COALESCE(SUM(model_call_count),0), COALESCE(SUM(tool_call_count),0)
                FROM obs_agent_trace
                WHERE start_time >= ? AND start_time < ?
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new HeaderCallSums(rs.getLong(1), rs.getLong(2));
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("header call sums failed", ex);
        }
    }

    public Optional<LocalDateTime> latestTraceStart() {
        String sql = "SELECT MAX(start_time) FROM obs_trace_lookup";
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                Timestamp ts = rs.getTimestamp(1);
                return ts == null ? Optional.empty() : Optional.of(ts.toLocalDateTime());
            }
            return Optional.empty();
        } catch (SQLException ex) {
            throw new ObsQueryException("latest trace failed", ex);
        }
    }

    public long countTraces(
            LocalDateTime from,
            LocalDateTime to,
            String traceId,
            String tenantId,
            String agentType,
            String status,
            Boolean hasError) {
        StringBuilder sql = new StringBuilder(
                "SELECT COUNT(*) FROM obs_agent_trace WHERE start_time >= ? AND start_time < ?");
        List<Object> params = new ArrayList<>();
        params.add(Timestamp.valueOf(from));
        params.add(Timestamp.valueOf(to));
        appendTraceFilters(sql, params, traceId, tenantId, agentType, status, hasError);
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("count traces failed", ex);
        }
    }

    public List<TraceListItem> listTraces(
            LocalDateTime from,
            LocalDateTime to,
            String traceId,
            String tenantId,
            String agentType,
            String status,
            Boolean hasError,
            int offset,
            int limit) {
        StringBuilder sql = new StringBuilder(
                """
                SELECT start_time, end_time, trace_id, tenant_id, org_id, agent_type, session_id, staff_id,
                       duration_ms, status, abort_reason, error_code, error_message, detail_sampled,
                       token_prompt, token_completion, token_total, token_complete,
                       model_call_count, tool_call_count
                FROM obs_agent_trace
                WHERE start_time >= ? AND start_time < ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(Timestamp.valueOf(from));
        params.add(Timestamp.valueOf(to));
        appendTraceFilters(sql, params, traceId, tenantId, agentType, status, hasError);
        sql.append(" ORDER BY start_time DESC LIMIT ? OFFSET ?");
        params.add(limit);
        params.add(offset);
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql.toString())) {
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                List<TraceListItem> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(mapTrace(rs));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("list traces failed", ex);
        }
    }

    public Optional<TraceListItem> findTraceById(String traceId) {
        String lookup =
                "SELECT start_time FROM obs_trace_lookup WHERE trace_id = ?";
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(lookup)) {
            ps.setString(1, traceId);
            LocalDateTime start;
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                start = rs.getTimestamp(1).toLocalDateTime();
            }
            String sql =
                    """
                    SELECT start_time, end_time, trace_id, tenant_id, org_id, agent_type, session_id, staff_id,
                           duration_ms, status, abort_reason, error_code, error_message, detail_sampled,
                           token_prompt, token_completion, token_total, token_complete,
                           model_call_count, tool_call_count
                    FROM obs_agent_trace
                    WHERE start_time = ? AND trace_id = ?
                    """;
            try (PreparedStatement ps2 = c.prepareStatement(sql)) {
                ps2.setTimestamp(1, Timestamp.valueOf(start));
                ps2.setString(2, traceId);
                try (ResultSet rs = ps2.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(mapTrace(rs));
                }
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("find trace failed", ex);
        }
    }

    public List<SpanItem> listSpans(LocalDateTime traceStart, String traceId) {
        String sql =
                """
                SELECT span_id, parent_span_id, span_type, span_name, start_time, end_time,
                       duration_ms, status, error_code, error_message
                FROM obs_agent_span
                WHERE trace_start_time = ? AND trace_id = ?
                ORDER BY start_time
                """;
        return queryList(sql, traceStart, traceId, rs -> new SpanItem(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                ts(rs, 5),
                ts(rs, 6),
                longObj(rs, 7),
                rs.getString(8),
                rs.getString(9),
                rs.getString(10)));
    }

    public List<ModelItem> listModels(LocalDateTime traceStart, String traceId) {
        String sql =
                """
                SELECT model_call_id, model_code, source, prompt_tokens, completion_tokens, total_tokens,
                       duration_ms, status, error_code
                FROM obs_model_call
                WHERE trace_start_time = ? AND trace_id = ?
                ORDER BY model_call_id
                """;
        return queryList(sql, traceStart, traceId, rs -> new ModelItem(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                intObj(rs, 4),
                intObj(rs, 5),
                intObj(rs, 6),
                longObj(rs, 7),
                rs.getString(8),
                rs.getString(9)));
    }

    public List<ToolItem> listTools(LocalDateTime traceStart, String traceId) {
        String sql =
                """
                SELECT tool_call_id, tool_code, tool_name, via, effect, duration_ms, status, error_code, result_chars
                FROM obs_tool_call
                WHERE trace_start_time = ? AND trace_id = ?
                ORDER BY tool_call_id
                """;
        return queryList(sql, traceStart, traceId, rs -> new ToolItem(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                longObj(rs, 6),
                rs.getString(7),
                rs.getString(8),
                intObj(rs, 9)));
    }

    public List<EventItem> listEvents(LocalDateTime traceStart, String traceId) {
        String sql =
                """
                SELECT event_id, event_category, event_type, event_code, event_summary, event_time, severity
                FROM obs_agent_event
                WHERE trace_start_time = ? AND trace_id = ?
                ORDER BY event_time
                """;
        return queryList(sql, traceStart, traceId, rs -> new EventItem(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                rs.getString(5),
                ts(rs, 6),
                rs.getString(7)));
    }

    public List<ErrorItem> listErrors(LocalDateTime traceStart, String traceId) {
        String sql =
                """
                SELECT error_id, error_type, error_code, error_message, occurred_at
                FROM obs_agent_error
                WHERE trace_start_time = ? AND trace_id = ?
                ORDER BY occurred_at
                """;
        return queryList(sql, traceStart, traceId, rs -> new ErrorItem(
                rs.getString(1),
                rs.getString(2),
                rs.getString(3),
                rs.getString(4),
                ts(rs, 5)));
    }

    public List<ToolAgg> toolAgg(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT tool_code, MAX(tool_name),
                       COUNT(*),
                       SUM(CASE WHEN status = 'OK' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status IN ('FAILED','ERROR') THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status = 'REJECTED' THEN 1 ELSE 0 END),
                       AVG(duration_ms)
                FROM obs_tool_call
                WHERE trace_start_time >= ? AND trace_start_time < ?
                GROUP BY tool_code
                ORDER BY COUNT(*) DESC
                LIMIT 100
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<ToolAgg> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new ToolAgg(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getLong(3),
                            rs.getLong(4),
                            rs.getLong(5),
                            rs.getLong(6),
                            rs.getObject(7) == null ? null : rs.getDouble(7)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("tool agg failed", ex);
        }
    }

    public List<ModelAgg> modelAgg(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT COALESCE(model_code,'(unknown)'), COALESCE(source,'(unknown)'),
                       COUNT(*),
                       SUM(CASE WHEN status = 'OK' THEN 1 ELSE 0 END),
                       SUM(CASE WHEN status IN ('ERROR','FAILED') THEN 1 ELSE 0 END),
                       SUM(prompt_tokens), SUM(completion_tokens), AVG(duration_ms)
                FROM obs_model_call
                WHERE trace_start_time >= ? AND trace_start_time < ?
                GROUP BY COALESCE(model_code,'(unknown)'), COALESCE(source,'(unknown)')
                ORDER BY COUNT(*) DESC
                LIMIT 100
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<ModelAgg> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new ModelAgg(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getLong(3),
                            rs.getLong(4),
                            rs.getLong(5),
                            longObj(rs, 6),
                            longObj(rs, 7),
                            rs.getObject(8) == null ? null : rs.getDouble(8)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("model agg failed", ex);
        }
    }

    public List<EventItem> securityEvents(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT event_id, event_category, event_type, event_code, event_summary, event_time, severity
                FROM obs_agent_event
                WHERE trace_start_time >= ? AND trace_start_time < ?
                  AND event_category IN ('SECURITY_BLOCK','PERMISSION_DENY')
                ORDER BY event_time DESC
                LIMIT 200
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<EventItem> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new EventItem(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            rs.getString(5),
                            ts(rs, 6),
                            rs.getString(7)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("security events failed", ex);
        }
    }

    public List<ErrorItem> technicalErrors(LocalDateTime from, LocalDateTime to) {
        String sql =
                """
                SELECT error_id, error_type, error_code, error_message, occurred_at
                FROM obs_agent_error
                WHERE trace_start_time >= ? AND trace_start_time < ?
                ORDER BY occurred_at DESC
                LIMIT 200
                """;
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(from));
            ps.setTimestamp(2, Timestamp.valueOf(to));
            try (ResultSet rs = ps.executeQuery()) {
                List<ErrorItem> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new ErrorItem(
                            rs.getString(1),
                            rs.getString(2),
                            rs.getString(3),
                            rs.getString(4),
                            ts(rs, 5)));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("technical errors failed", ex);
        }
    }

    private static void appendTraceFilters(
            StringBuilder sql,
            List<Object> params,
            String traceId,
            String tenantId,
            String agentType,
            String status,
            Boolean hasError) {
        if (traceId != null && !traceId.isBlank()) {
            sql.append(" AND trace_id = ?");
            params.add(traceId.trim());
        }
        if (tenantId != null && !tenantId.isBlank()) {
            sql.append(" AND tenant_id = ?");
            params.add(tenantId.trim());
        }
        if (agentType != null && !agentType.isBlank()) {
            sql.append(" AND agent_type = ?");
            params.add(agentType.trim());
        }
        if (status != null && !status.isBlank()) {
            sql.append(" AND status = ?");
            params.add(status.trim());
        }
        if (Boolean.TRUE.equals(hasError)) {
            sql.append(" AND (error_code IS NOT NULL OR status IN ('FAILED','BLOCKED'))");
        } else if (Boolean.FALSE.equals(hasError)) {
            sql.append(" AND error_code IS NULL AND status NOT IN ('FAILED','BLOCKED')");
        }
    }

    private static void bind(PreparedStatement ps, List<Object> params) throws SQLException {
        for (int i = 0; i < params.size(); i++) {
            Object v = params.get(i);
            if (v == null) {
                ps.setNull(i + 1, Types.NULL);
            } else {
                ps.setObject(i + 1, v);
            }
        }
    }

    private static TraceListItem mapTrace(ResultSet rs) throws SQLException {
        return new TraceListItem(
                rs.getString("trace_id"),
                rs.getTimestamp("start_time").toLocalDateTime(),
                ts(rs, "end_time"),
                rs.getString("tenant_id"),
                rs.getString("org_id"),
                rs.getString("agent_type"),
                rs.getString("session_id"),
                rs.getString("staff_id"),
                rs.getLong("duration_ms"),
                rs.getString("status"),
                rs.getString("abort_reason"),
                rs.getString("error_code"),
                rs.getString("error_message"),
                rs.getInt("detail_sampled") == 1,
                intObj(rs, "token_prompt"),
                intObj(rs, "token_completion"),
                intObj(rs, "token_total"),
                rs.getInt("token_complete") == 1,
                rs.getInt("model_call_count"),
                rs.getInt("tool_call_count"));
    }

    private <T> List<T> queryList(String sql, LocalDateTime traceStart, String traceId, RowMap<T> map) {
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, Timestamp.valueOf(traceStart));
            ps.setString(2, traceId);
            try (ResultSet rs = ps.executeQuery()) {
                List<T> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(map.map(rs));
                }
                return out;
            }
        } catch (SQLException ex) {
            throw new ObsQueryException("detail query failed", ex);
        }
    }

    private static LocalDateTime ts(ResultSet rs, int i) throws SQLException {
        Timestamp t = rs.getTimestamp(i);
        return t == null ? null : t.toLocalDateTime();
    }

    private static LocalDateTime ts(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toLocalDateTime();
    }

    private static Integer intObj(ResultSet rs, int i) throws SQLException {
        int v = rs.getInt(i);
        return rs.wasNull() ? null : v;
    }

    private static Integer intObj(ResultSet rs, String col) throws SQLException {
        int v = rs.getInt(col);
        return rs.wasNull() ? null : v;
    }

    private static Long longObj(ResultSet rs, int i) throws SQLException {
        long v = rs.getLong(i);
        return rs.wasNull() ? null : v;
    }

    @FunctionalInterface
    private interface RowMap<T> {
        T map(ResultSet rs) throws SQLException;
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

    public record HeaderCallSums(long modelCallCount, long toolCallCount) {}

    public static final class ObsQueryException extends RuntimeException {
        public ObsQueryException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
