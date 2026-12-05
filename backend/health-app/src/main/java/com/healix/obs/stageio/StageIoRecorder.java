package com.healix.obs.stageio;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.healix.agent.observation.stageio.AgentStageIoRecord;
import com.healix.agent.observation.stageio.AgentStageIoSink;
import com.healix.agent.observation.stageio.IoCaptureLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 将 {@link AgentStageIo} 记录异步写入 {@code obs_agent_stage_io}。
 * 不进入 Full Trace CompletenessLedger，避免改动已签收完备性契约。
 */
public final class StageIoRecorder implements AgentStageIoSink, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(StageIoRecorder.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final StageIoStore store;
    private final ExecutorService executor;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    public StageIoRecorder(StageIoStore store) {
        this.store = Objects.requireNonNull(store, "store");
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "healix-stage-io-writer");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void accept(AgentStageIoRecord record) {
        if (record == null || closed.get()) {
            return;
        }
        try {
            executor.execute(() -> writeSafe(record));
        } catch (RejectedExecutionException ex) {
            log.debug("stage-io queue rejected traceId={}", record.traceId());
        } catch (Throwable t) {
            log.debug("stage-io accept failed", t);
        }
    }

    private void writeSafe(AgentStageIoRecord record) {
        try {
            IoCaptureLevel level = levelFromRecord(record);
            String tenantId = "UNKNOWN";
            String agentType = "PATIENT";
            long startMs = record.startedAtMs() > 0 ? record.startedAtMs() : System.currentTimeMillis();
            LocalDateTime started = LocalDateTime.ofInstant(Instant.ofEpochMilli(startMs), ZONE);
            LocalDateTime finished = LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(record.finishedAtMs() > 0 ? record.finishedAtMs() : startMs), ZONE);
            LocalDateTime traceStart = started;
            if (record.attributes() != null) {
                String t = record.attributes().get("tenantId");
                if (t != null && !t.isBlank()) {
                    tenantId = t;
                }
                String a = record.attributes().get("agentType");
                if (a != null && !a.isBlank()) {
                    agentType = a;
                }
                String ts = record.attributes().get("traceStartMs");
                if (ts != null) {
                    try {
                        traceStart = LocalDateTime.ofInstant(Instant.ofEpochMilli(Long.parseLong(ts)), ZONE);
                    } catch (NumberFormatException ignored) {
                        // keep
                    }
                }
            }

            String inputJson = StageIoRedactor.toJson(record.inputPayload(), level);
            String outputJson = StageIoRedactor.toJson(record.outputPayload(), level);
            String attrs = null;
            try {
                attrs = MAPPER.writeValueAsString(record.attributes());
            } catch (Exception ignored) {
                attrs = "{}";
            }
            ObsStageIoRow row = new ObsStageIoRow(
                    traceStart,
                    record.traceId(),
                    record.spanId(),
                    record.parentSpanId(),
                    tenantId,
                    agentType,
                    record.stage().name(),
                    record.status().name(),
                    record.reasonCode(),
                    started,
                    finished,
                    record.durationMs(),
                    record.payloadType(),
                    record.payloadVersion(),
                    record.sensitivityLevel(),
                    record.redactionStatus(),
                    record.captureStatus(),
                    StageIoRedactor.summarize(record.inputPayload(), 256),
                    StageIoRedactor.summarize(record.outputPayload(), 256),
                    inputJson,
                    outputJson,
                    attrs);
            store.insert(row);
        } catch (Throwable t) {
            log.debug("stage-io write failed stage={} traceId={}", record.stage(), record.traceId(), t);
        }
    }

    private static IoCaptureLevel levelFromRecord(AgentStageIoRecord record) {
        String r = record.redactionStatus();
        if ("STRIPPED".equals(r)) {
            return IoCaptureLevel.METADATA;
        }
        if ("FULL_INTERNAL".equals(r)) {
            return IoCaptureLevel.FULL_DETAIL;
        }
        if ("REDACTED".equals(r)) {
            return IoCaptureLevel.REDACTED_DETAIL;
        }
        return IoCaptureLevel.REDACTED_DETAIL;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            executor.shutdownNow();
        }
    }
}
