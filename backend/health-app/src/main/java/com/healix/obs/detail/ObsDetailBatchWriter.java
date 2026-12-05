package com.healix.obs.detail;

import com.healix.obs.ObsWriteCounters;
import com.healix.obs.core.ObsSqlErrors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 明细批量写入。失败不回滚已提交的核心头。
 * 整批失败后改逐行；1062 视为幂等成功；重试最多 3 次、总等待 ≤ 1000ms。
 */
public final class ObsDetailBatchWriter {

    private static final Logger log = LoggerFactory.getLogger(ObsDetailBatchWriter.class);

    public static final int MAX_ATTEMPTS = 3;
    public static final long MAX_WAIT_MILLIS = 1000L;
    private static final long[] BACKOFF_MILLIS = {100L, 300L};

    private final DataSource dataSource;
    private final ObsDetailStore store;
    private final ObsWriteCounters counters;
    private final Sleeper sleeper;

    public ObsDetailBatchWriter(DataSource dataSource, ObsDetailStore store, ObsWriteCounters counters) {
        this(dataSource, store, counters, Thread::sleep);
    }

    /** 测试可注入 sleeper，避免真实等待。 */
    public ObsDetailBatchWriter(DataSource dataSource, ObsDetailStore store, ObsWriteCounters counters, Sleeper sleeper) {
        this.dataSource = Objects.requireNonNull(dataSource);
        this.store = Objects.requireNonNull(store);
        this.counters = Objects.requireNonNull(counters);
        this.sleeper = Objects.requireNonNull(sleeper);
    }

    /** @return 成功写入（含 1062 幂等）的条数；保留兼容。 */
    public int writeAll(List<ObsDetailPayload> batch) {
        return (int) writeAllDetailed(batch).stream()
                .filter(r -> r.outcome() == com.healix.agent.observation.fulltrace.EvidenceOutcome.SUCCESS)
                .count();
    }

    /**
     * C2：逐条 (traceId, detailId) 写结果。一批可跨多 Trace。
     * <p>不得用本列表 size 相等推导某 Trace 全部 Expect 完成。
     */
    public List<DetailWriteResult> writeAllDetailed(List<ObsDetailPayload> batch) {
        if (batch == null || batch.isEmpty()) {
            return List.of();
        }
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_WAIT_MILLIS);
        try {
            writeBatchOnce(batch);
            return successAll(batch);
        } catch (SQLException ex) {
            if (!ObsSqlErrors.isRetryable(ex) && !ObsSqlErrors.isDuplicateKey(ex)) {
                return writeRowByRowDetailed(batch, deadline);
            }
        }
        for (int attempt = 2; attempt <= MAX_ATTEMPTS; attempt++) {
            long remaining = remainingWaitMillis(deadline);
            if (remaining <= 0L) {
                break;
            }
            long sleep = Math.min(BACKOFF_MILLIS[Math.min(attempt - 2, BACKOFF_MILLIS.length - 1)], remaining);
            try {
                sleeper.sleep(sleep);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                counters.incrementWriteFail();
                // 中断发生在重试等待：前序批次已回滚，记 FAILED（非启发式 UNCERTAIN）
                return failedAll(batch);
            }
            try {
                writeBatchOnce(batch);
                return successAll(batch);
            } catch (SQLException ex) {
                if (!ObsSqlErrors.isRetryable(ex)) {
                    return writeRowByRowDetailed(batch, deadline);
                }
            }
        }
        return writeRowByRowDetailed(batch, deadline);
    }

    private List<DetailWriteResult> writeRowByRowDetailed(List<ObsDetailPayload> batch, long deadlineNanos) {
        List<DetailWriteResult> results = new ArrayList<>(batch.size());
        for (ObsDetailPayload payload : batch) {
            if (writeOneWithRetry(payload, deadlineNanos)) {
                results.add(DetailWriteResult.success(payload.traceId(), payload.detailId()));
            } else {
                counters.incrementWriteFail();
                results.add(DetailWriteResult.failed(payload.traceId(), payload.detailId()));
            }
        }
        return results;
    }

    private static List<DetailWriteResult> successAll(List<ObsDetailPayload> batch) {
        List<DetailWriteResult> results = new ArrayList<>(batch.size());
        for (ObsDetailPayload payload : batch) {
            results.add(DetailWriteResult.success(payload.traceId(), payload.detailId()));
        }
        return results;
    }

    private static List<DetailWriteResult> failedAll(List<ObsDetailPayload> batch) {
        List<DetailWriteResult> results = new ArrayList<>(batch.size());
        for (ObsDetailPayload payload : batch) {
            results.add(DetailWriteResult.failed(payload.traceId(), payload.detailId()));
        }
        return results;
    }

    private boolean writeOneWithRetry(ObsDetailPayload payload, long deadlineNanos) {
        SQLException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                writeOne(payload);
                return true;
            } catch (SQLException ex) {
                if (ObsSqlErrors.isDuplicateKey(ex)) {
                    return true;
                }
                if (ObsSqlErrors.isNonRetryableDataError(ex) || !ObsSqlErrors.isRetryable(ex)) {
                    log.warn("obs detail write non-retryable kind={} detailId={}",
                            payload.kind(), payload.detailId(), ex);
                    return false;
                }
                last = ex;
                if (attempt >= MAX_ATTEMPTS) {
                    break;
                }
                long remaining = remainingWaitMillis(deadlineNanos);
                if (remaining <= 0L) {
                    break;
                }
                long sleep = Math.min(BACKOFF_MILLIS[Math.min(attempt - 1, BACKOFF_MILLIS.length - 1)], remaining);
                try {
                    sleeper.sleep(sleep);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        if (last != null) {
            log.warn("obs detail write exhausted kind={} detailId={}", payload.kind(), payload.detailId(), last);
        }
        return false;
    }

    private void writeBatchOnce(List<ObsDetailPayload> batch) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                for (ObsDetailPayload payload : batch) {
                    writeOn(connection, payload);
                }
                connection.commit();
            } catch (SQLException ex) {
                silentRollback(connection);
                throw ex;
            }
        }
    }

    private void writeOne(ObsDetailPayload payload) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                writeOn(connection, payload);
                connection.commit();
            } catch (SQLException ex) {
                silentRollback(connection);
                throw ex;
            }
        }
    }

    private void writeOn(Connection connection, ObsDetailPayload payload) throws SQLException {
        switch (payload) {
            case ObsSpanDetail span -> store.insertSpan(connection, span);
            case ObsModelDetail model -> store.upsertModel(connection, model);
            case ObsToolDetail tool -> store.insertTool(connection, tool);
            case ObsEventDetail event -> store.insertEvent(connection, event);
            case ObsErrorDetail error -> store.insertError(connection, error);
        }
    }

    private static long remainingWaitMillis(long deadlineNanos) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        return remainingNanos <= 0L ? 0L : TimeUnit.NANOSECONDS.toMillis(remainingNanos);
    }

    private static void silentRollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException ignored) {
            // ignore
        }
    }

    @FunctionalInterface
    public interface Sleeper {
        void sleep(long millis) throws InterruptedException;
    }
}
