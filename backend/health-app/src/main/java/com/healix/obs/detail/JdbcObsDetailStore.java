package com.healix.obs.detail;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.Map;

/** JDBC 明细写入。模型行用绝对值覆盖，禁止 token 累加。 */
public final class JdbcObsDetailStore implements ObsDetailStore {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final String INSERT_SPAN =
            """
            INSERT INTO obs_agent_span (
                trace_start_time, trace_id, span_id, parent_span_id, tenant_id, agent_type,
                span_type, span_name, start_time, end_time, duration_ms, status,
                input_summary, output_summary, error_code, error_message, attributes
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String UPSERT_MODEL =
            """
            INSERT INTO obs_model_call (
                trace_start_time, trace_id, model_call_id, span_id, provider_code, model_code, source,
                prompt_tokens, completion_tokens, total_tokens, duration_ms, status, error_code, retry_count
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON DUPLICATE KEY UPDATE
                span_id = COALESCE(VALUES(span_id), span_id),
                provider_code = COALESCE(VALUES(provider_code), provider_code),
                model_code = COALESCE(VALUES(model_code), model_code),
                source = COALESCE(VALUES(source), source),
                prompt_tokens = COALESCE(VALUES(prompt_tokens), prompt_tokens),
                completion_tokens = COALESCE(VALUES(completion_tokens), completion_tokens),
                total_tokens = COALESCE(VALUES(total_tokens), total_tokens),
                duration_ms = COALESCE(VALUES(duration_ms), duration_ms),
                status = COALESCE(VALUES(status), status),
                error_code = COALESCE(VALUES(error_code), error_code),
                retry_count = COALESCE(VALUES(retry_count), retry_count)
            """;

    private static final String INSERT_TOOL =
            """
            INSERT INTO obs_tool_call (
                trace_start_time, trace_id, tool_call_id, span_id, tool_code, tool_name, agent_type,
                tool_category, effect, via, duration_ms, status, error_code, retry_count, result_chars
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_EVENT =
            """
            INSERT INTO obs_agent_event (
                trace_start_time, trace_id, event_id, span_id, tenant_id, agent_type,
                event_category, event_type, event_code, event_summary, event_time, severity
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private static final String INSERT_ERROR =
            """
            INSERT INTO obs_agent_error (
                trace_start_time, trace_id, error_id, span_id, error_type, error_code,
                error_message, stack_summary, occurred_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;

    private final int statementTimeoutSeconds;

    public JdbcObsDetailStore(int statementTimeoutMs) {
        this.statementTimeoutSeconds = Math.max(1, (int) Math.ceil(statementTimeoutMs / 1000.0));
    }

    @Override
    public void insertSpan(Connection connection, ObsSpanDetail detail) throws SQLException {
        Map<String, String> attrs = ObsRedactor.filterSpanAttributes(detail.attributes());
        try (PreparedStatement ps = connection.prepareStatement(INSERT_SPAN)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(detail.traceStartTime()));
            ps.setString(i++, detail.traceId());
            ps.setString(i++, detail.spanId());
            setNullableString(ps, i++, detail.parentSpanId());
            ps.setString(i++, detail.tenantId());
            ps.setString(i++, detail.agentType());
            ps.setString(i++, detail.spanType());
            ps.setString(i++, detail.spanName());
            ps.setTimestamp(i++, Timestamp.valueOf(detail.startTime()));
            if (detail.endTime() == null) {
                ps.setNull(i++, Types.TIMESTAMP);
            } else {
                ps.setTimestamp(i++, Timestamp.valueOf(detail.endTime()));
            }
            setNullableLong(ps, i++, detail.durationMs());
            ps.setString(i++, detail.status());
            setNullableString(ps, i++, detail.inputSummary());
            setNullableString(ps, i++, detail.outputSummary());
            setNullableString(ps, i++, detail.errorCode());
            setNullableString(ps, i++, ObsRedactor.sanitizeMessage(detail.errorMessage()));
            if (attrs.isEmpty()) {
                ps.setNull(i, Types.VARCHAR);
            } else {
                try {
                    ps.setString(i, JSON.writeValueAsString(attrs));
                } catch (JsonProcessingException e) {
                    throw new SQLException("span attributes json", e);
                }
            }
            ps.executeUpdate();
        }
    }

    @Override
    public void upsertModel(Connection connection, ObsModelDetail detail) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(UPSERT_MODEL)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(detail.traceStartTime()));
            ps.setString(i++, detail.traceId());
            ps.setString(i++, detail.modelCallId());
            setNullableString(ps, i++, detail.spanId());
            setNullableString(ps, i++, detail.providerCode());
            setNullableString(ps, i++, detail.modelCode());
            setNullableString(ps, i++, detail.source());
            setNullableInt(ps, i++, detail.promptTokens());
            setNullableInt(ps, i++, detail.completionTokens());
            setNullableInt(ps, i++, detail.totalTokens());
            setNullableLong(ps, i++, detail.durationMs());
            setNullableString(ps, i++, detail.status());
            setNullableString(ps, i++, detail.errorCode());
            setNullableInt(ps, i, detail.retryCount());
            ps.executeUpdate();
        }
    }

    @Override
    public void insertTool(Connection connection, ObsToolDetail detail) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(INSERT_TOOL)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(detail.traceStartTime()));
            ps.setString(i++, detail.traceId());
            ps.setString(i++, detail.toolCallId());
            setNullableString(ps, i++, detail.spanId());
            ps.setString(i++, detail.toolCode());
            setNullableString(ps, i++, detail.toolName());
            ps.setString(i++, detail.agentType());
            setNullableString(ps, i++, detail.toolCategory());
            setNullableString(ps, i++, detail.effect());
            setNullableString(ps, i++, detail.via());
            setNullableLong(ps, i++, detail.durationMs());
            ps.setString(i++, detail.status());
            setNullableString(ps, i++, detail.errorCode());
            setNullableInt(ps, i++, detail.retryCount());
            setNullableInt(ps, i, detail.resultChars());
            ps.executeUpdate();
        }
    }

    @Override
    public void insertEvent(Connection connection, ObsEventDetail detail) throws SQLException {
        if (!ObsRedactor.allowedEventCategory(detail.eventCategory())) {
            throw new SQLException("disallowed event_category: " + detail.eventCategory(), "22000", 1366);
        }
        try (PreparedStatement ps = connection.prepareStatement(INSERT_EVENT)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(detail.traceStartTime()));
            ps.setString(i++, detail.traceId());
            ps.setString(i++, detail.eventId());
            setNullableString(ps, i++, detail.spanId());
            ps.setString(i++, detail.tenantId());
            ps.setString(i++, detail.agentType());
            ps.setString(i++, detail.eventCategory());
            ps.setString(i++, detail.eventType());
            ps.setString(i++, detail.eventCode());
            setNullableString(ps, i++, ObsRedactor.sanitizeMessage(detail.eventSummary()));
            ps.setTimestamp(i++, Timestamp.valueOf(detail.eventTime()));
            ps.setString(i, detail.severity());
            ps.executeUpdate();
        }
    }

    @Override
    public void insertError(Connection connection, ObsErrorDetail detail) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(INSERT_ERROR)) {
            applyTimeout(ps);
            int i = 1;
            ps.setTimestamp(i++, Timestamp.valueOf(detail.traceStartTime()));
            ps.setString(i++, detail.traceId());
            ps.setString(i++, detail.errorId());
            setNullableString(ps, i++, detail.spanId());
            ps.setString(i++, detail.errorType());
            setNullableString(ps, i++, detail.errorCode());
            setNullableString(ps, i++, ObsRedactor.sanitizeMessage(detail.errorMessage()));
            setNullableString(ps, i++, ObsRedactor.sanitizeStackSummary(detail.stackSummary()));
            ps.setTimestamp(i, Timestamp.valueOf(detail.occurredAt()));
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

    private static void setNullableLong(PreparedStatement ps, int index, Long value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.BIGINT);
        } else {
            ps.setLong(index, value);
        }
    }
}
