package com.healix.obs.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 可注入故障点的内存核心存储，用于验证事务原子性与 1062 语义。
 * 不是真实 MySQL；真实事务行为见 {@link ObsCoreTxnWriterMysqlIT}。
 */
public final class InMemoryObsCoreStore implements ObsCoreStore {

    public enum FailPoint {
        NONE,
        LOOKUP_INSERT,
        HEADER_INSERT,
        HOURLY_UPSERT,
        LOOKUP_DUPLICATE,
        HEADER_DUPLICATE,
        LOOKUP_DATA_ERROR,
        HEADER_DATA_ERROR,
        HOURLY_RETRYABLE,
        CONNECTION_TIMEOUT
    }

    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, ReentrantLock> rowLocks = new ConcurrentHashMap<>();
    private final Map<String, ObsLookupSnapshot> lookups = new ConcurrentHashMap<>();
    private final Map<String, ObsCoreWriteRequest> headers = new ConcurrentHashMap<>();
    private final Map<String, HourlyRow> hourlies = new ConcurrentHashMap<>();
    private final ThreadLocal<Tx> tx = new ThreadLocal<>();

    private volatile FailPoint failPoint = FailPoint.NONE;
    private final AtomicInteger hourlyUpserts = new AtomicInteger();
    private final AtomicInteger lookupInserts = new AtomicInteger();
    private final AtomicInteger headerInserts = new AtomicInteger();
    private volatile int retryableFailsRemaining;

    public void setFailPoint(FailPoint failPoint) {
        this.failPoint = failPoint;
    }

    public void setRetryableFailsRemaining(int n) {
        this.retryableFailsRemaining = n;
    }

    public int hourlyUpserts() {
        return hourlyUpserts.get();
    }

    public int lookupInserts() {
        return lookupInserts.get();
    }

    public int headerInserts() {
        return headerInserts.get();
    }

    /** 当前内存中已提交 header 条数（PERF / 测试观测）。 */
    public int headerCount() {
        return headers.size();
    }

    public Optional<ObsLookupSnapshot> lookup(String traceId) {
        return Optional.ofNullable(lookups.get(traceId));
    }

    public Optional<ObsCoreWriteRequest> header(String traceId) {
        return Optional.ofNullable(headers.get(traceId));
    }

    public Optional<HourlyRow> hourly(LocalDateTime bucketStart, String tenantId, String agentType) {
        return Optional.ofNullable(hourlies.get(hourlyKey(bucketStart, tenantId, agentType)));
    }

    public long requestCount(LocalDateTime bucketStart, String tenantId, String agentType) {
        return hourly(bucketStart, tenantId, agentType).map(h -> h.requestCount).orElse(0L);
    }

    public Connection openConnection() {
        return new InMemoryConnection(this);
    }

    void begin(InMemoryConnection connection) {
        tx.set(new Tx(connection));
    }

    void commit(InMemoryConnection connection) throws SQLException {
        Tx current = requireTx(connection);
        lock.lock();
        try {
            // lookup / header 已在 insert 时预占；提交时只合并 hourly 并释放行锁
            for (Map.Entry<String, HourlyDelta> e : current.hourlyDeltas.entrySet()) {
                hourlies.merge(e.getKey(), e.getValue().toRow(), HourlyRow::plus);
            }
            releaseRowLocks(current);
            current.clear();
        } finally {
            lock.unlock();
            tx.remove();
        }
    }

    void rollback(InMemoryConnection connection) {
        Tx current = tx.get();
        if (current == null || current.connection != connection) {
            return;
        }
        lock.lock();
        try {
            for (String traceId : current.lookupRemoves) {
                lookups.remove(traceId);
            }
            for (String traceId : current.headerWrites.keySet()) {
                headers.remove(traceId);
            }
            releaseRowLocks(current);
            current.clear();
        } finally {
            lock.unlock();
            tx.remove();
        }
    }

    private void releaseRowLocks(Tx current) {
        for (String traceId : current.heldRowLocks) {
            ReentrantLock row = rowLocks.get(traceId);
            if (row != null && row.isHeldByCurrentThread()) {
                row.unlock();
            }
        }
        current.heldRowLocks.clear();
    }

    private void holdRowLock(Tx current, String traceId) {
        if (current.heldRowLocks.contains(traceId)) {
            return;
        }
        ReentrantLock row = rowLocks.computeIfAbsent(traceId, id -> new ReentrantLock());
        row.lock();
        current.heldRowLocks.add(traceId);
    }

    @Override
    public void insertLookup(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        Tx current = requireTx(connection);
        maybeFail(FailPoint.LOOKUP_INSERT, FailPoint.LOOKUP_DATA_ERROR, FailPoint.CONNECTION_TIMEOUT);
        holdRowLock(current, stored.traceId());
        lock.lock();
        try {
            if (failPoint == FailPoint.LOOKUP_DUPLICATE
                    || lookups.containsKey(stored.traceId())
                    || current.lookupWrites.containsKey(stored.traceId())) {
                throw duplicate("obs_trace_lookup");
            }
            lookups.put(stored.traceId(), stored);
            current.lookupRemoves.add(stored.traceId());
            current.lookupWrites.put(stored.traceId(), stored);
            lookupInserts.incrementAndGet();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Optional<ObsLookupSnapshot> selectLookupForUpdate(Connection connection, String traceId)
            throws SQLException {
        Tx current = requireTx(connection);
        holdRowLock(current, traceId);
        lock.lock();
        try {
            if (current.lookupWrites.containsKey(traceId)) {
                return Optional.of(current.lookupWrites.get(traceId));
            }
            return Optional.ofNullable(lookups.get(traceId));
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void insertHeader(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        Tx current = requireTx(connection);
        maybeFail(FailPoint.HEADER_INSERT, FailPoint.HEADER_DATA_ERROR, FailPoint.CONNECTION_TIMEOUT);
        lock.lock();
        try {
            String key = stored.traceId();
            if (failPoint == FailPoint.HEADER_DUPLICATE
                    || headers.containsKey(key)
                    || current.headerWrites.containsKey(key)) {
                throw duplicate("obs_agent_trace");
            }
            headers.put(key, request);
            current.headerWrites.put(key, request);
            headerInserts.incrementAndGet();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void upsertHourly(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException {
        Tx current = requireTx(connection);
        if (failPoint == FailPoint.HOURLY_RETRYABLE && retryableFailsRemaining > 0) {
            retryableFailsRemaining--;
            throw retryable("deadlock");
        }
        maybeFail(FailPoint.HOURLY_UPSERT, FailPoint.HOURLY_UPSERT, FailPoint.CONNECTION_TIMEOUT);
        String key = hourlyKey(stored.startTime().withMinute(0).withSecond(0).withNano(0),
                stored.tenantId(), stored.agentType());
        current.hourlyDeltas.merge(key, HourlyDelta.from(request, stored), HourlyDelta::plus);
        hourlyUpserts.incrementAndGet();
    }

    private void maybeFail(FailPoint hardFail, FailPoint dataFail, FailPoint timeout) throws SQLException {
        if (failPoint == hardFail) {
            throw retryable("forced failure at " + hardFail);
        }
        if (failPoint == dataFail && dataFail != FailPoint.HOURLY_UPSERT) {
            throw dataError("forced data error at " + dataFail);
        }
        if (failPoint == timeout) {
            throw retryable("connection timeout");
        }
        if (failPoint == FailPoint.HOURLY_UPSERT && hardFail == FailPoint.HOURLY_UPSERT) {
            throw retryable("forced hourly failure");
        }
    }

    private Tx requireTx(Connection connection) throws SQLException {
        Tx current = tx.get();
        if (current == null || current.connection != connection) {
            throw new SQLException("no active transaction", "25000", 0);
        }
        return current;
    }

    private static String hourlyKey(LocalDateTime bucket, String tenantId, String agentType) {
        return bucket + "|" + tenantId + "|" + agentType;
    }

    private static SQLException duplicate(String table) {
        return new SQLException("Duplicate entry for key '" + table + "'", "23000", ObsSqlErrors.DUPLICATE_KEY);
    }

    private static SQLException dataError(String message) {
        return new SQLException(message, "22001", ObsSqlErrors.DATA_TOO_LONG);
    }

    private static SQLException retryable(String message) {
        return new SQLException(message, "40001", ObsSqlErrors.DEADLOCK);
    }

    public static final class HourlyRow {
        public final long requestCount;
        public final long successCount;
        public final long tokenIncompleteCount;
        public final long durationSumMs;
        public final long tokenPromptSum;
        public final long tokenCompletionSum;
        public final long tokenTotalSum;

        HourlyRow(
                long requestCount,
                long successCount,
                long tokenIncompleteCount,
                long durationSumMs,
                long tokenPromptSum,
                long tokenCompletionSum,
                long tokenTotalSum) {
            this.requestCount = requestCount;
            this.successCount = successCount;
            this.tokenIncompleteCount = tokenIncompleteCount;
            this.durationSumMs = durationSumMs;
            this.tokenPromptSum = tokenPromptSum;
            this.tokenCompletionSum = tokenCompletionSum;
            this.tokenTotalSum = tokenTotalSum;
        }

        HourlyRow plus(HourlyRow other) {
            return new HourlyRow(
                    requestCount + other.requestCount,
                    successCount + other.successCount,
                    tokenIncompleteCount + other.tokenIncompleteCount,
                    durationSumMs + other.durationSumMs,
                    tokenPromptSum + other.tokenPromptSum,
                    tokenCompletionSum + other.tokenCompletionSum,
                    tokenTotalSum + other.tokenTotalSum);
        }
    }

    private static final class HourlyDelta {
        private final HourlyRow row;

        private HourlyDelta(HourlyRow row) {
            this.row = row;
        }

        static HourlyDelta from(ObsCoreWriteRequest request, ObsLookupSnapshot stored) {
            long success = "SUCCESS".equals(stored.status()) ? 1L : 0L;
            long incomplete = request.tokenComplete() ? 0L : 1L;
            long prompt = request.tokenPrompt() == null ? 0L : request.tokenPrompt();
            long completion = request.tokenCompletion() == null ? 0L : request.tokenCompletion();
            long total = request.tokenTotal() == null ? 0L : request.tokenTotal();
            return new HourlyDelta(new HourlyRow(1, success, incomplete, request.durationMs(), prompt, completion, total));
        }

        HourlyDelta plus(HourlyDelta other) {
            return new HourlyDelta(row.plus(other.row));
        }

        HourlyRow toRow() {
            return row;
        }
    }

    private static final class Tx {
        final InMemoryConnection connection;
        final Map<String, ObsLookupSnapshot> lookupWrites = new LinkedHashMap<>();
        final java.util.Set<String> lookupRemoves = new java.util.HashSet<>();
        final Map<String, ObsCoreWriteRequest> headerWrites = new LinkedHashMap<>();
        final Map<String, HourlyDelta> hourlyDeltas = new LinkedHashMap<>();
        final java.util.Set<String> heldRowLocks = new java.util.LinkedHashSet<>();

        Tx(InMemoryConnection connection) {
            this.connection = connection;
        }

        void clear() {
            lookupWrites.clear();
            lookupRemoves.clear();
            headerWrites.clear();
            hourlyDeltas.clear();
            heldRowLocks.clear();
        }
    }

    /**
     * 最小 Connection 替身，只支持本测试需要的事务边界。
     */
    public static final class InMemoryConnection implements Connection {
        private final InMemoryObsCoreStore store;
        private boolean closed;
        private boolean autoCommit = true;

        InMemoryConnection(InMemoryObsCoreStore store) {
            this.store = store;
        }

        InMemoryObsCoreStore store() {
            return store;
        }

        @Override
        public void setAutoCommit(boolean autoCommit) throws SQLException {
            this.autoCommit = autoCommit;
            if (!autoCommit) {
                store.begin(this);
            }
        }

        @Override
        public boolean getAutoCommit() {
            return autoCommit;
        }

        @Override
        public void commit() throws SQLException {
            store.commit(this);
            autoCommit = true;
        }

        @Override
        public void rollback() {
            store.rollback(this);
            autoCommit = true;
        }

        @Override
        public void close() {
            if (!autoCommit) {
                store.rollback(this);
            }
            closed = true;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }

        @Override
        public java.sql.DatabaseMetaData getMetaData() {
            return null;
        }

        // --- unused JDBC methods ---
        @Override public java.sql.Statement createStatement() { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String sql) { throw unsupported(); }
        @Override public java.sql.CallableStatement prepareCall(String sql) { throw unsupported(); }
        @Override public String nativeSQL(String sql) { return sql; }
        @Override public void setReadOnly(boolean readOnly) { }
        @Override public boolean isReadOnly() { return false; }
        @Override public void setCatalog(String catalog) { }
        @Override public String getCatalog() { return null; }
        @Override public void setTransactionIsolation(int level) { }
        @Override public int getTransactionIsolation() { return Connection.TRANSACTION_READ_COMMITTED; }
        @Override public java.sql.SQLWarning getWarnings() { return null; }
        @Override public void clearWarnings() { }
        @Override public java.sql.Statement createStatement(int a, int b) { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String s, int a, int b) { throw unsupported(); }
        @Override public java.sql.CallableStatement prepareCall(String s, int a, int b) { throw unsupported(); }
        @Override public java.util.Map<String, Class<?>> getTypeMap() { return Map.of(); }
        @Override public void setTypeMap(java.util.Map<String, Class<?>> map) { }
        @Override public void setHoldability(int holdability) { }
        @Override public int getHoldability() { return 0; }
        @Override public java.sql.Savepoint setSavepoint() { throw unsupported(); }
        @Override public java.sql.Savepoint setSavepoint(String name) { throw unsupported(); }
        @Override public void rollback(java.sql.Savepoint savepoint) { }
        @Override public void releaseSavepoint(java.sql.Savepoint savepoint) { }
        @Override public java.sql.Statement createStatement(int a, int b, int c) { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String s, int a, int b, int c) { throw unsupported(); }
        @Override public java.sql.CallableStatement prepareCall(String s, int a, int b, int c) { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String s, int a) { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String s, int[] a) { throw unsupported(); }
        @Override public java.sql.PreparedStatement prepareStatement(String s, String[] a) { throw unsupported(); }
        @Override public java.sql.Clob createClob() { throw unsupported(); }
        @Override public java.sql.Blob createBlob() { throw unsupported(); }
        @Override public java.sql.NClob createNClob() { throw unsupported(); }
        @Override public java.sql.SQLXML createSQLXML() { throw unsupported(); }
        @Override public boolean isValid(int timeout) { return !closed; }
        @Override public void setClientInfo(String name, String value) { }
        @Override public void setClientInfo(java.util.Properties properties) { }
        @Override public String getClientInfo(String name) { return null; }
        @Override public java.util.Properties getClientInfo() { return new java.util.Properties(); }
        @Override public java.sql.Array createArrayOf(String typeName, Object[] elements) { throw unsupported(); }
        @Override public java.sql.Struct createStruct(String typeName, Object[] attributes) { throw unsupported(); }
        @Override public void setSchema(String schema) { }
        @Override public String getSchema() { return null; }
        @Override public void abort(java.util.concurrent.Executor executor) { close(); }
        @Override public void setNetworkTimeout(java.util.concurrent.Executor executor, int milliseconds) { }
        @Override public int getNetworkTimeout() { return 0; }
        @Override public <T> T unwrap(Class<T> iface) { throw unsupported(); }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }

        private static UnsupportedOperationException unsupported() {
            return new UnsupportedOperationException("InMemoryConnection stub");
        }
    }

    public static final class InMemoryDataSource implements javax.sql.DataSource {
        private final InMemoryObsCoreStore store;

        public InMemoryDataSource(InMemoryObsCoreStore store) {
            this.store = Objects.requireNonNull(store);
        }

        @Override
        public Connection getConnection() {
            return store.openConnection();
        }

        @Override
        public Connection getConnection(String username, String password) {
            return getConnection();
        }

        @Override public java.io.PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(java.io.PrintWriter out) { }
        @Override public void setLoginTimeout(int seconds) { }
        @Override public int getLoginTimeout() { return 0; }
        @Override public java.util.logging.Logger getParentLogger() { return java.util.logging.Logger.getGlobal(); }
        @Override public <T> T unwrap(Class<T> iface) { throw new UnsupportedOperationException(); }
        @Override public boolean isWrapperFor(Class<?> iface) { return false; }
    }
}
