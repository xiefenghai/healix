package com.healix.obs.detail;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 明细写入替身。支持故障注入与 model 绝对值覆盖。 */
public final class InMemoryObsDetailStore implements ObsDetailStore {

    enum FailMode {
        NONE,
        ALWAYS_RETRYABLE,
        ALWAYS_DATA_ERROR,
        FAIL_N_THEN_OK
    }

    private final Map<String, ObsSpanDetail> spans = new ConcurrentHashMap<>();
    private final Map<String, ObsModelDetail> models = new ConcurrentHashMap<>();
    private final Map<String, ObsToolDetail> tools = new ConcurrentHashMap<>();
    private final Map<String, ObsEventDetail> events = new ConcurrentHashMap<>();
    private final Map<String, ObsErrorDetail> errors = new ConcurrentHashMap<>();
    private final List<ObsDetailPayload> writeLog = new ArrayList<>();
    private final AtomicInteger writeCalls = new AtomicInteger();

    private volatile FailMode failMode = FailMode.NONE;
    private volatile int remainingFails;

    void setFailMode(FailMode mode) {
        this.failMode = mode;
    }

    void setRemainingFails(int n) {
        this.remainingFails = n;
    }

    /** PERF Mode-M / Driver：注入明细写失败（DATA_ERROR），不连接外部 DB。 */
    public void injectPerfDataError() {
        setFailMode(FailMode.ALWAYS_DATA_ERROR);
    }

    /** PERF：清除写失败注入。 */
    public void clearPerfFailMode() {
        setFailMode(FailMode.NONE);
        remainingFails = 0;
    }

    int writeCalls() {
        return writeCalls.get();
    }

    List<ObsDetailPayload> writeLog() {
        synchronized (writeLog) {
            return List.copyOf(writeLog);
        }
    }

    /** 跨包测试用。 */
    public List<ObsDetailPayload> allWritten() {
        return writeLog();
    }

    Optional<ObsSpanDetail> span(String spanId) {
        return Optional.ofNullable(spans.get(spanId));
    }

    Optional<ObsModelDetail> model(String modelCallId) {
        return Optional.ofNullable(models.get(modelCallId));
    }

    Optional<ObsToolDetail> tool(String toolCallId) {
        return Optional.ofNullable(tools.get(toolCallId));
    }

    Optional<ObsEventDetail> event(String eventId) {
        return Optional.ofNullable(events.get(eventId));
    }

    Optional<ObsErrorDetail> error(String errorId) {
        return Optional.ofNullable(errors.get(errorId));
    }

    long countByTrace(String traceId) {
        return writeLog().stream().filter(p -> p.traceId().equals(traceId)).count();
    }

    @Override
    public void insertSpan(Connection connection, ObsSpanDetail detail) throws SQLException {
        beforeWrite();
        if (spans.putIfAbsent(detail.spanId(), detail) != null) {
            throw duplicate();
        }
        record(detail);
    }

    @Override
    public void upsertModel(Connection connection, ObsModelDetail detail) throws SQLException {
        beforeWrite();
        models.compute(detail.modelCallId(), (id, existing) -> mergeModel(existing, detail));
        record(detail);
    }

    @Override
    public void insertTool(Connection connection, ObsToolDetail detail) throws SQLException {
        beforeWrite();
        if (tools.putIfAbsent(detail.toolCallId(), detail) != null) {
            throw duplicate();
        }
        record(detail);
    }

    @Override
    public void insertEvent(Connection connection, ObsEventDetail detail) throws SQLException {
        beforeWrite();
        if (!ObsRedactor.allowedEventCategory(detail.eventCategory())) {
            throw new SQLException("bad category", "22000", 1366);
        }
        if (events.putIfAbsent(detail.eventId(), detail) != null) {
            throw duplicate();
        }
        record(detail);
    }

    @Override
    public void insertError(Connection connection, ObsErrorDetail detail) throws SQLException {
        beforeWrite();
        if (errors.putIfAbsent(detail.errorId(), detail) != null) {
            throw duplicate();
        }
        record(detail);
    }

    private void beforeWrite() throws SQLException {
        writeCalls.incrementAndGet();
        switch (failMode) {
            case NONE -> {
            }
            case ALWAYS_RETRYABLE -> throw retryable();
            case ALWAYS_DATA_ERROR -> throw dataError();
            case FAIL_N_THEN_OK -> {
                if (remainingFails > 0) {
                    remainingFails--;
                    throw retryable();
                }
            }
        }
    }

    private void record(ObsDetailPayload payload) {
        synchronized (writeLog) {
            writeLog.add(payload);
        }
    }

    private static ObsModelDetail mergeModel(ObsModelDetail existing, ObsModelDetail incoming) {
        if (existing == null) {
            return incoming;
        }
        return new ObsModelDetail(
                incoming.detailId(),
                existing.traceId(),
                existing.traceStartTime(),
                existing.modelCallId(),
                coalesce(incoming.spanId(), existing.spanId()),
                coalesce(incoming.providerCode(), existing.providerCode()),
                coalesce(incoming.modelCode(), existing.modelCode()),
                coalesce(incoming.source(), existing.source()),
                coalesce(incoming.promptTokens(), existing.promptTokens()),
                coalesce(incoming.completionTokens(), existing.completionTokens()),
                coalesce(incoming.totalTokens(), existing.totalTokens()),
                coalesce(incoming.durationMs(), existing.durationMs()),
                coalesce(incoming.status(), existing.status()),
                coalesce(incoming.errorCode(), existing.errorCode()),
                coalesce(incoming.retryCount(), existing.retryCount()));
    }

    private static <T> T coalesce(T newer, T older) {
        return newer != null ? newer : older;
    }

    private static SQLException duplicate() {
        return new SQLException("Duplicate entry", "23000", 1062);
    }

    private static SQLException retryable() {
        return new SQLException("deadlock", "40001", 1213);
    }

    private static SQLException dataError() {
        return new SQLException("data too long", "22001", 1406);
    }
}
