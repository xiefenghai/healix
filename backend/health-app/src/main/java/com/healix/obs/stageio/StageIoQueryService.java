package com.healix.obs.stageio;

import com.healix.common.exception.BusinessException;
import com.healix.obs.ObservationWriteSupport;
import com.healix.security.OpsSecurity;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class StageIoQueryService {

    private final ObjectProvider<ObservationWriteSupport> writeSupportProvider;
    private final ObjectProvider<DataSource> dataSourceProvider;

    public StageIoQueryService(
            ObjectProvider<ObservationWriteSupport> writeSupportProvider,
            ObjectProvider<DataSource> dataSourceProvider) {
        this.writeSupportProvider = writeSupportProvider;
        this.dataSourceProvider = dataSourceProvider;
    }

    public record StageListItem(
            String spanId,
            String parentSpanId,
            String stage,
            String status,
            String reasonCode,
            LocalDateTime startedAt,
            LocalDateTime finishedAt,
            Long durationMs,
            String captureStatus,
            String redactionStatus,
            String inputSummary,
            String outputSummary) {}

    public record StageDetail(
            StageListItem meta,
            String payloadType,
            String payloadVersion,
            String sensitivityLevel,
            String inputPayload,
            String outputPayload,
            String attributesJson) {}

    public record StageTimelineResponse(
            String traceId, int stageCount, List<StageListItem> stages, String note) {}

    public StageTimelineResponse timeline(String traceId) {
        OpsSecurity.requireSuperAdmin();
        if (traceId == null || traceId.isBlank()) {
            throw new BusinessException(400, "traceId 必填");
        }
        DataSource ds = resolveDs();
        if (ds == null) {
            return new StageTimelineResponse(traceId.trim(), 0, List.of(), "观测库未就绪");
        }
        try {
            List<StageListItem> items = listStages(ds, traceId.trim());
            return new StageTimelineResponse(
                    traceId.trim(),
                    items.size(),
                    items,
                    items.isEmpty() ? "无节点 I/O（采集 OFF 或尚未写入）" : null);
        } catch (Exception ex) {
            throw new BusinessException(500, "读取 Stage I/O 失败");
        }
    }

    public StageDetail detail(String traceId, String spanId) {
        OpsSecurity.requireSuperAdmin();
        if (traceId == null || spanId == null || traceId.isBlank() || spanId.isBlank()) {
            throw new BusinessException(400, "traceId/spanId 必填");
        }
        DataSource ds = resolveDs();
        if (ds == null) {
            throw new BusinessException(404, "观测库未就绪");
        }
        try {
            StageDetail d = findStage(ds, traceId.trim(), spanId.trim());
            if (d == null) {
                throw new BusinessException(404, "节点不存在");
            }
            return d;
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException(500, "读取节点详情失败");
        }
    }

    private DataSource resolveDs() {
        ObservationWriteSupport support = writeSupportProvider.getIfAvailable();
        if (support != null
                && support.state() == ObservationWriteSupport.State.READY
                && support.dataSource().isPresent()) {
            return support.dataSource().get();
        }
        return dataSourceProvider.getIfAvailable();
    }

    private static List<StageListItem> listStages(DataSource ds, String traceId) throws Exception {
        String sql = """
                SELECT span_id, parent_span_id, stage, status, reason_code, started_at, finished_at,
                       duration_ms, capture_status, redaction_status, input_summary, output_summary
                FROM obs_agent_stage_io
                WHERE trace_id = ?
                ORDER BY started_at ASC, span_id ASC
                """;
        try (Connection c = ds.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, traceId);
            try (ResultSet rs = ps.executeQuery()) {
                List<StageListItem> out = new ArrayList<>();
                while (rs.next()) {
                    out.add(new StageListItem(
                            rs.getString("span_id"),
                            rs.getString("parent_span_id"),
                            rs.getString("stage"),
                            rs.getString("status"),
                            rs.getString("reason_code"),
                            rs.getTimestamp("started_at").toLocalDateTime(),
                            rs.getTimestamp("finished_at") == null
                                    ? null
                                    : rs.getTimestamp("finished_at").toLocalDateTime(),
                            rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"),
                            rs.getString("capture_status"),
                            rs.getString("redaction_status"),
                            rs.getString("input_summary"),
                            rs.getString("output_summary")));
                }
                return out;
            }
        }
    }

    private static StageDetail findStage(DataSource ds, String traceId, String spanId) throws Exception {
        String sql = """
                SELECT span_id, parent_span_id, stage, status, reason_code, started_at, finished_at,
                       duration_ms, capture_status, redaction_status, input_summary, output_summary,
                       payload_type, payload_version, sensitivity_level, input_payload, output_payload, attributes
                FROM obs_agent_stage_io
                WHERE trace_id = ? AND span_id = ?
                LIMIT 1
                """;
        try (Connection c = ds.getConnection();
                PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, traceId);
            ps.setString(2, spanId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                StageListItem meta = new StageListItem(
                        rs.getString("span_id"),
                        rs.getString("parent_span_id"),
                        rs.getString("stage"),
                        rs.getString("status"),
                        rs.getString("reason_code"),
                        rs.getTimestamp("started_at").toLocalDateTime(),
                        rs.getTimestamp("finished_at") == null
                                ? null
                                : rs.getTimestamp("finished_at").toLocalDateTime(),
                        rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"),
                        rs.getString("capture_status"),
                        rs.getString("redaction_status"),
                        rs.getString("input_summary"),
                        rs.getString("output_summary"));
                return new StageDetail(
                        meta,
                        rs.getString("payload_type"),
                        rs.getString("payload_version"),
                        rs.getString("sensitivity_level"),
                        rs.getString("input_payload"),
                        rs.getString("output_payload"),
                        rs.getString("attributes"));
            }
        }
    }
}
