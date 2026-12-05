package com.healix.obs.core;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDateTime;
import java.util.Optional;

/** 基于 JDBC 的核心三表访问。不使用业务 SqlSession，不使用 INSERT IGNORE。 */
public final class JdbcObsCoreStore implements ObsCoreStore {

    private static final String INSERT_LOOKUP =
            """
            INSERT INTO obs_trace_lookup (trace_id, start_time, tenant_id, agent_type, status)
            VALUES (?, ?, ?, ?, ?)
            """;

    private static final String SELECT_LOOKUP_FOR_UPDATE =
            """
            SELECT trace_id, start_time, tenant_id, agent_type, status
            FROM obs_trace_lookup
            WHERE trace_id = ?
            FOR UPDATE
            """;

    private static final String INSERT_HEADER =
            """
            INSERT INTO obs_agent_trace (
                start_time, trace_id, execution_id, tenant_id, org_id, agent_type,
                session_id, account_id, people_id, staff_id, request_summary,
                end_time, duration_ms, status, abort_reason, error_code, error_message,
                detail_sampled, token_prompt, token_completion, token_total, token_complete,
                model_call_count, tool_call_count, infra_trace_id
            ) VALUES (
                ?, ?, ?, ?, ?, ?,
                ?, ?, ?, ?, ?,
                ?, ?, ?, ?, ?, ?,
                ?, ?, ?, ?, ?,
                ?, ?, ?
            )
            """;

    private static final String UPSERT_HOURLY =
            """
            INSERT INTO obs_trace_hourly (
                bucket_start, tenant_id, agent_type,
                request_count, success_count, failed_count, blocked_count, degraded_count, aborted_count,
                duration_sum_ms, token_prompt_sum, token_completion_sum, token_total_sum, token_incomplete_count,
                hist_le_100, hist_le_300, hist_le_1000, hist_le_3000,
                hist_le_10000, hist_le_30000, hist_le_60000, hist_gt_60000
            ) VALUES (
                ?, ?, ?,
                1, ?, ?, ?, ?, ?,
                ?, ?, ?, ?, ?,
                ?, ?, ?, ?,
                ?, ?, ?, ?
            )
            ON DUPLICATE KEY UPDATE
                request_count = request_count + 1,
                success_count = success_count + VALUES(success_count),
                failed_count = failed_count + VALUES(failed_count),
                blocked_count = blocked_count + VALUES(blocked_count),
                degraded_count = degraded_count + VALUES(degraded_count),
                aborted_count = aborted_count + VALUES(aborted_count),
                duration_sum_ms = duration_sum_ms + VALUES(duration_sum_ms),
                token_prompt_sum = token_prompt_sum + VALUES(token_prompt_sum),
                token_completion_sum = token_completion_sum + VALUES(token_completion_sum),
                token_total_sum = token_total_sum + VALUES(token_total_sum),
                token_incomplete_count = token_incomplete_count + VALUES(token_incomplete_count),
                hist_le_100 = hist_le_100 + VALUES(hist_le_100),
                hist_le_300 = hist_le_300 + VALUES(hist_le_300),
                hist_le_1000 = hist_le_1000 + VALUES(hist_le_1000),
                hist_le_3000 = hist_le_3000 + VALUES(hist_le_3000),
                hist_le_10000 = hist_le_10000 + VALUES(hist_le_10000),
                hist_le_30000 = hist_le_30000 + VALUES(hist_le_30000),
                hist_le_60000 = hist_le_60000 + VALUES(hist_le_60000),
                hist_gt_60000 = hist_gt_60000 + VALUES(hist_gt_60000)
            """;

    private final int statementTimeoutSeconds;

    public JdbcObsCoreStore(int statementTimeoutMs) {
        this.statementTimeoutSeconds = Math.max(1, (int) Math.ceil(statementTimeoutMs / 1000.0));
    }

    @Override
    public void insertLookup(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(INSERT_LOOKUP)) {
            applyTimeout(ps);
            ps.setString(1, stored.traceId());
            ps.setTimestamp(2, Timestamp.valueOf(stored.startTime()));
            ps.setString(3, stored.tenantId());
            ps.setString(4, stored.agentType());
            ps.setString(5, stored.status());
            ps.executeUpdate();
        }
    }

    @Override
    public Optional<ObsLookupSnapshot> selectLookupForUpdate(Connection connection, String traceId)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(SELECT_LOOKUP_FOR_UPDATE)) {
            applyTimeout(ps);
            ps.setString(1, traceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ObsLookupSnapshot(
                        rs.getString("trace_id"),
                        rs.getTimestamp("start_time").toLocalDateTime(),
                        rs.getString("tenant_id"),
                        rs.getString("agent_type"),
                        rs.getString("status")));
            }
        }
    }

    @Override
    public void insertHeader(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(INSERT_HEADER)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(stored.startTime()));
            ps.setString(i++, stored.traceId());
            ps.setString(i++, request.executionId());
            ps.setString(i++, stored.tenantId());
            setNullableString(ps, i++, request.orgId());
            ps.setString(i++, stored.agentType());
            setNullableString(ps, i++, request.sessionId());
            setNullableString(ps, i++, request.accountId());
            setNullableString(ps, i++, request.peopleId());
            setNullableString(ps, i++, request.staffId());
            setNullableString(ps, i++, request.requestSummary());
            if (request.endTime() == null) {
                ps.setNull(i++, Types.TIMESTAMP);
            } else {
                ps.setTimestamp(i++, Timestamp.valueOf(request.endTime()));
            }
            ps.setLong(i++, request.durationMs());
            ps.setString(i++, stored.status());
            setNullableString(ps, i++, request.abortReason());
            setNullableString(ps, i++, request.errorCode());
            setNullableString(ps, i++, request.errorMessage());
            ps.setInt(i++, request.detailSampled() ? 1 : 0);
            setNullableInt(ps, i++, request.tokenPrompt());
            setNullableInt(ps, i++, request.tokenCompletion());
            setNullableInt(ps, i++, request.tokenTotal());
            ps.setInt(i++, request.tokenComplete() ? 1 : 0);
            ps.setInt(i++, request.modelCallCount());
            ps.setInt(i++, request.toolCallCount());
            setNullableString(ps, i, request.infraTraceId());
            ps.executeUpdate();
        }
    }

    @Override
    public void upsertHourly(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        LocalDateTime bucket = stored.startTime().withMinute(0).withSecond(0).withNano(0);
        long[] status = statusIncrements(stored.status());
        long prompt = request.tokenPrompt() == null ? 0L : request.tokenPrompt().longValue();
        long completion = request.tokenCompletion() == null ? 0L : request.tokenCompletion().longValue();
        long total = request.tokenTotal() == null ? 0L : request.tokenTotal().longValue();
        long incomplete = request.tokenComplete() ? 0L : 1L;
        long[] hist = histogramIncrements(request.durationMs());

        try (PreparedStatement ps = connection.prepareStatement(UPSERT_HOURLY)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(bucket));
            ps.setString(i++, stored.tenantId());
            ps.setString(i++, stored.agentType());
            ps.setLong(i++, status[0]);
            ps.setLong(i++, status[1]);
            ps.setLong(i++, status[2]);
            ps.setLong(i++, status[3]);
            ps.setLong(i++, status[4]);
            ps.setLong(i++, request.durationMs());
            ps.setLong(i++, prompt);
            ps.setLong(i++, completion);
            ps.setLong(i++, total);
            ps.setLong(i++, incomplete);
            for (long h : hist) {
                ps.setLong(i++, h);
            }
            ps.executeUpdate();
        }
    }

    private void applyTimeout(PreparedStatement ps) throws SQLException {
        ps.setQueryTimeout(statementTimeoutSeconds);
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }

    private static void setNullableInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, value);
        }
    }

    /** success, failed, blocked, degraded, aborted */
    static long[] statusIncrements(String status) {
        long[] out = new long[5];
        switch (status) {
            case "SUCCESS" -> out[0] = 1;
            case "FAILED" -> out[1] = 1;
            case "BLOCKED" -> out[2] = 1;
            case "DEGRADED" -> out[3] = 1;
            case "ABORTED" -> out[4] = 1;
            default -> out[1] = 1;
        }
        return out;
    }

    static long[] histogramIncrements(long durationMs) {
        long[] out = new long[8];
        out[HourlyBucket.ofDuration(durationMs).ordinal()] = 1L;
        return out;
    }
}
