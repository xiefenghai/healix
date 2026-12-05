package com.healix.obs.stageio;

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

public final class JdbcStageIoStore implements StageIoStore {

    private static final String INSERT = """
            INSERT INTO obs_agent_stage_io (
              trace_start_time, trace_id, span_id, parent_span_id, tenant_id, agent_type,
              stage, status, reason_code, started_at, finished_at, duration_ms,
              payload_type, payload_version, sensitivity_level, redaction_status, capture_status,
              input_summary, output_summary, input_payload, output_payload, attributes
            ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
            """;

    private static final String LIST = """
            SELECT trace_start_time, trace_id, span_id, parent_span_id, tenant_id, agent_type,
                   stage, status, reason_code, started_at, finished_at, duration_ms,
                   payload_type, payload_version, sensitivity_level, redaction_status, capture_status,
                   input_summary, output_summary, input_payload, output_payload, attributes
            FROM obs_agent_stage_io
            WHERE trace_start_time = ? AND trace_id = ?
            ORDER BY started_at ASC, span_id ASC
            """;

    private static final String FIND = """
            SELECT trace_start_time, trace_id, span_id, parent_span_id, tenant_id, agent_type,
                   stage, status, reason_code, started_at, finished_at, duration_ms,
                   payload_type, payload_version, sensitivity_level, redaction_status, capture_status,
                   input_summary, output_summary, input_payload, output_payload, attributes
            FROM obs_agent_stage_io
            WHERE trace_start_time = ? AND trace_id = ? AND span_id = ?
            """;

    private final DataSource dataSource;

    public JdbcStageIoStore(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void insert(ObsStageIoRow row) throws SQLException {
        // 观测池默认 autoCommit=false，必须显式 commit，否则连接归还后回滚
        try (Connection c = dataSource.getConnection()) {
            boolean prev = c.getAutoCommit();
            try (PreparedStatement ps = c.prepareStatement(INSERT)) {
                int i = 1;
                ps.setTimestamp(i++, Timestamp.valueOf(row.traceStartTime()));
                ps.setString(i++, row.traceId());
                ps.setString(i++, row.spanId());
                setNullable(ps, i++, row.parentSpanId());
                ps.setString(i++, row.tenantId());
                ps.setString(i++, row.agentType());
                ps.setString(i++, row.stage());
                ps.setString(i++, row.status());
                setNullable(ps, i++, row.reasonCode());
                ps.setTimestamp(i++, Timestamp.valueOf(row.startedAt()));
                if (row.finishedAt() == null) {
                    ps.setNull(i++, Types.TIMESTAMP);
                } else {
                    ps.setTimestamp(i++, Timestamp.valueOf(row.finishedAt()));
                }
                if (row.durationMs() == null) {
                    ps.setNull(i++, Types.BIGINT);
                } else {
                    ps.setLong(i++, row.durationMs());
                }
                ps.setString(i++, row.payloadType());
                ps.setString(i++, row.payloadVersion());
                ps.setString(i++, row.sensitivityLevel());
                ps.setString(i++, row.redactionStatus());
                ps.setString(i++, row.captureStatus());
                setNullable(ps, i++, row.inputSummary());
                setNullable(ps, i++, row.outputSummary());
                setNullable(ps, i++, row.inputPayload());
                setNullable(ps, i++, row.outputPayload());
                setNullable(ps, i, row.attributesJson());
                ps.executeUpdate();
                if (!prev) {
                    c.commit();
                }
            } catch (SQLException ex) {
                if (!prev) {
                    try {
                        c.rollback();
                    } catch (SQLException ignored) {
                        // ignore
                    }
                }
                throw ex;
            } finally {
                try {
                    c.setAutoCommit(prev);
                } catch (SQLException ignored) {
                    // ignore
                }
            }
        }
    }

    @Override
    public List<ObsStageIoRow> listByTrace(LocalDateTime traceStartTime, String traceId) throws SQLException {
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(LIST)) {
            ps.setTimestamp(1, Timestamp.valueOf(traceStartTime));
            ps.setString(2, traceId);
            try (ResultSet rs = ps.executeQuery()) {
                List<ObsStageIoRow> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(map(rs));
                }
                return out;
            }
        }
    }

    @Override
    public ObsStageIoRow find(LocalDateTime traceStartTime, String traceId, String spanId) throws SQLException {
        try (Connection c = dataSource.getConnection();
                PreparedStatement ps = c.prepareStatement(FIND)) {
            ps.setTimestamp(1, Timestamp.valueOf(traceStartTime));
            ps.setString(2, traceId);
            ps.setString(3, spanId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return map(rs);
            }
        }
    }

    private static ObsStageIoRow map(ResultSet rs) throws SQLException {
        return new ObsStageIoRow(
                rs.getTimestamp("trace_start_time").toLocalDateTime(),
                rs.getString("trace_id"),
                rs.getString("span_id"),
                rs.getString("parent_span_id"),
                rs.getString("tenant_id"),
                rs.getString("agent_type"),
                rs.getString("stage"),
                rs.getString("status"),
                rs.getString("reason_code"),
                rs.getTimestamp("started_at").toLocalDateTime(),
                rs.getTimestamp("finished_at") == null ? null : rs.getTimestamp("finished_at").toLocalDateTime(),
                rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"),
                rs.getString("payload_type"),
                rs.getString("payload_version"),
                rs.getString("sensitivity_level"),
                rs.getString("redaction_status"),
                rs.getString("capture_status"),
                rs.getString("input_summary"),
                rs.getString("output_summary"),
                rs.getString("input_payload"),
                rs.getString("output_payload"),
                rs.getString("attributes"));
    }

    private static void setNullable(PreparedStatement ps, int i, String v) throws SQLException {
        if (v == null) {
            ps.setNull(i, Types.VARCHAR);
        } else {
            ps.setString(i, v);
        }
    }
}
