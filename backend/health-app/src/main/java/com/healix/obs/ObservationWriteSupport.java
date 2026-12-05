package com.healix.obs;

import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.zaxxer.hikari.HikariDataSource;

import javax.sql.DataSource;
import java.util.Optional;

/**
 * 观测写入基础设施持有者。
 *
 * <ul>
 *   <li>{@link State#DISABLED}：采集关闭，未创建池</li>
 *   <li>{@link State#DEGRADED}：开启但池初始化失败，业务仍可启动</li>
 *   <li>{@link State#READY}：池与写入器可用</li>
 * </ul>
 */
public final class ObservationWriteSupport implements AutoCloseable {

    public enum State {
        DISABLED,
        DEGRADED,
        READY
    }

    private final State state;
    private final DataSource dataSource;
    private final ObsCoreTxnWriter writer;
    private final PendingCoreTxnHandler pendingHandler;
    private final ObsWriteCounters counters;
    private final String degradeReason;

    private ObservationWriteSupport(
            State state,
            DataSource dataSource,
            ObsCoreTxnWriter writer,
            PendingCoreTxnHandler pendingHandler,
            ObsWriteCounters counters,
            String degradeReason) {
        this.state = state;
        this.dataSource = dataSource;
        this.writer = writer;
        this.pendingHandler = pendingHandler;
        this.counters = counters;
        this.degradeReason = degradeReason;
    }

    public static ObservationWriteSupport disabled() {
        return new ObservationWriteSupport(State.DISABLED, null, null, null, new ObsWriteCounters(), null);
    }

    public static ObservationWriteSupport degraded(String reason) {
        return new ObservationWriteSupport(State.DEGRADED, null, null, null, new ObsWriteCounters(), reason);
    }

    public static ObservationWriteSupport ready(
            DataSource dataSource,
            ObsCoreTxnWriter writer,
            PendingCoreTxnHandler pendingHandler,
            ObsWriteCounters counters) {
        return new ObservationWriteSupport(State.READY, dataSource, writer, pendingHandler, counters, null);
    }

    public State state() {
        return state;
    }

    public boolean poolCreated() {
        return dataSource != null;
    }

    public Optional<DataSource> dataSource() {
        return Optional.ofNullable(dataSource);
    }

    public Optional<ObsCoreTxnWriter> writer() {
        return Optional.ofNullable(writer);
    }

    public Optional<PendingCoreTxnHandler> pendingHandler() {
        return Optional.ofNullable(pendingHandler);
    }

    public ObsWriteCounters counters() {
        return counters;
    }

    public Optional<String> degradeReason() {
        return Optional.ofNullable(degradeReason);
    }

    /** 供测试断言：观测池最大连接数。 */
    public Optional<Integer> maximumPoolSize() {
        if (dataSource instanceof HikariDataSource hikari) {
            return Optional.of(hikari.getMaximumPoolSize());
        }
        return Optional.empty();
    }

    public Optional<Long> connectionTimeoutMs() {
        if (dataSource instanceof HikariDataSource hikari) {
            return Optional.of(hikari.getConnectionTimeout());
        }
        return Optional.empty();
    }

    @Override
    public void close() {
        if (dataSource instanceof HikariDataSource hikari && !hikari.isClosed()) {
            hikari.close();
        }
    }
}
