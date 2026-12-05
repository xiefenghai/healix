package com.healix.obs.core;

import com.healix.agent.observation.CoreTxnOutcome;
import com.healix.obs.ObsWriteCounters;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

/**
 * 核心事务写入器：lookup + header +（仅新头）hourly，同一事务。
 *
 * <p>重试语义（Implementation Plan）：整笔事务最多尝试 3 次（含首次），总等待不超过 1000ms。
 * 等待发生在写入线程，不得在请求线程调用本类。
 */
public final class ObsCoreTxnWriter {

    private static final Logger log = LoggerFactory.getLogger(ObsCoreTxnWriter.class);

    /** 含首次在内的最大尝试次数。 */
    public static final int MAX_ATTEMPTS = 3;

    /** 重试之间的总等待上限（毫秒）。 */
    public static final long MAX_WAIT_MILLIS = 1000L;

    /** 设计示例退避：第 1 次失败后 100ms，第 2 次失败后 300ms。 */
    private static final long[] BACKOFF_MILLIS = {100L, 300L};

    private final DataSource dataSource;
    private final ObsCoreStore store;
    private final ObsWriteCounters counters;
    private final Sleeper sleeper;

    public ObsCoreTxnWriter(DataSource dataSource, ObsCoreStore store, ObsWriteCounters counters) {
        this(dataSource, store, counters, Thread::sleep);
    }

    /** 测试可注入 sleeper，避免真实等待。 */
    public ObsCoreTxnWriter(DataSource dataSource, ObsCoreStore store, ObsWriteCounters counters, Sleeper sleeper) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.store = Objects.requireNonNull(store, "store");
        this.counters = Objects.requireNonNull(counters, "counters");
        this.sleeper = Objects.requireNonNull(sleeper, "sleeper");
    }

    /**
     * 提交一条 Trace 的核心事务。返回 {@link CoreTxnOutcome} 供批次 1 内核识别。
     * 不吞掉失败：最终失败返回 {@code FAILED} 并增加 write_fail。
     */
    public CoreTxnOutcome commit(ObsCoreWriteRequest request) {
        Objects.requireNonNull(request, "request");
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(MAX_WAIT_MILLIS);
        long waitedMillis = 0L;
        SQLException last = null;

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return runOnce(request);
            } catch (DuplicateAlreadyCommittedException dup) {
                return CoreTxnOutcome.ALREADY_COMMITTED;
            } catch (NonRetryableWriteException nonRetry) {
                counters.incrementWriteFail();
                log.warn("obs core txn non-retryable fail traceId={} code={}",
                        request.traceId(), nonRetry.sqlErrorCode(), nonRetry);
                return CoreTxnOutcome.FAILED;
            } catch (SQLException ex) {
                last = ex;
                if (!ObsSqlErrors.isRetryable(ex) || attempt >= MAX_ATTEMPTS) {
                    counters.incrementWriteFail();
                    log.warn("obs core txn fail traceId={} attempt={}", request.traceId(), attempt, ex);
                    return CoreTxnOutcome.FAILED;
                }
                long remaining = remainingWaitMillis(deadline);
                if (remaining <= 0L) {
                    counters.incrementWriteFail();
                    log.warn("obs core txn wait budget exhausted traceId={}", request.traceId(), ex);
                    return CoreTxnOutcome.FAILED;
                }
                long sleep = Math.min(BACKOFF_MILLIS[Math.min(attempt - 1, BACKOFF_MILLIS.length - 1)], remaining);
                try {
                    sleeper.sleep(sleep);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    counters.incrementWriteFail();
                    return CoreTxnOutcome.FAILED;
                }
                waitedMillis += sleep;
                if (waitedMillis > MAX_WAIT_MILLIS) {
                    counters.incrementWriteFail();
                    return CoreTxnOutcome.FAILED;
                }
            }
        }
        counters.incrementWriteFail();
        if (last != null) {
            log.warn("obs core txn exhausted attempts traceId={}", request.traceId(), last);
        }
        return CoreTxnOutcome.FAILED;
    }

    private CoreTxnOutcome runOnce(ObsCoreWriteRequest request) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try {
                ObsLookupSnapshot stored = ensureLookup(connection, request);
                try {
                    store.insertHeader(connection, request, stored);
                } catch (SQLException headerEx) {
                    if (ObsSqlErrors.isDuplicateKey(headerEx)) {
                        connection.rollback();
                        throw new DuplicateAlreadyCommittedException(headerEx);
                    }
                    if (ObsSqlErrors.isNonRetryableDataError(headerEx)) {
                        connection.rollback();
                        throw new NonRetryableWriteException(headerEx);
                    }
                    connection.rollback();
                    throw headerEx;
                }
                try {
                    store.upsertHourly(connection, request, stored);
                } catch (SQLException hourlyEx) {
                    if (ObsSqlErrors.isNonRetryableDataError(hourlyEx)) {
                        connection.rollback();
                        throw new NonRetryableWriteException(hourlyEx);
                    }
                    connection.rollback();
                    throw hourlyEx;
                }
                connection.commit();
                return CoreTxnOutcome.COMMITTED_NEW;
            } catch (DuplicateAlreadyCommittedException | NonRetryableWriteException typed) {
                throw typed;
            } catch (SQLException ex) {
                silentRollback(connection);
                throw ex;
            } catch (RuntimeException ex) {
                silentRollback(connection);
                SQLException sql = ObsSqlErrors.rootSql(ex);
                if (sql != null) {
                    throw sql;
                }
                throw ex;
            }
        }
    }

    /**
     * 步骤 1：新映射插入；已存在则 FOR UPDATE 锁住并用已存 start_time / tenant。
     * 并发下 INSERT 撞 1062 后改走 SELECT FOR UPDATE。
     */
    private ObsLookupSnapshot ensureLookup(Connection connection, ObsCoreWriteRequest request)
            throws SQLException {
        ObsLookupSnapshot candidate = new ObsLookupSnapshot(
                request.traceId(),
                request.startTime(),
                request.tenantId(),
                request.agentType(),
                request.status());
        try {
            store.insertLookup(connection, request, candidate);
            return candidate;
        } catch (SQLException insertEx) {
            if (!ObsSqlErrors.isDuplicateKey(insertEx)) {
                if (ObsSqlErrors.isNonRetryableDataError(insertEx)) {
                    connection.rollback();
                    throw new NonRetryableWriteException(insertEx);
                }
                connection.rollback();
                throw insertEx;
            }
            Optional<ObsLookupSnapshot> existing = store.selectLookupForUpdate(connection, request.traceId());
            if (existing.isEmpty()) {
                connection.rollback();
                throw insertEx;
            }
            ObsLookupSnapshot stored = existing.get();
            if (!Objects.equals(stored.tenantId(), request.tenantId())
                    || !Objects.equals(stored.agentType(), request.agentType())) {
                counters.incrementAttributionConflict();
            }
            return stored;
        }
    }

    private static long remainingWaitMillis(long deadlineNanos) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            return 0L;
        }
        return TimeUnit.NANOSECONDS.toMillis(remainingNanos);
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

    static final class DuplicateAlreadyCommittedException extends SQLException {
        DuplicateAlreadyCommittedException(SQLException cause) {
            super(cause.getMessage(), cause.getSQLState(), cause.getErrorCode(), cause);
        }
    }

    static final class NonRetryableWriteException extends SQLException {
        NonRetryableWriteException(SQLException cause) {
            super(cause.getMessage(), cause.getSQLState(), cause.getErrorCode(), cause);
        }

        int sqlErrorCode() {
            return getErrorCode();
        }
    }
}
