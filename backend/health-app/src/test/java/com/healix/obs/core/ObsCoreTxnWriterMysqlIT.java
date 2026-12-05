package com.healix.obs.core;

import com.healix.agent.observation.CoreTxnOutcome;
import com.healix.obs.ObsWriteCounters;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 MySQL 事务验收。环境不可用时 skip，不宣称通过。
 * 仅读写 obs_* 测试行，结束后删除；不执行 DDL。
 */
class ObsCoreTxnWriterMysqlIT {

    private static final String URL =
            "jdbc:mysql://127.0.0.1:3306/healix?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false";

    private HikariDataSource dataSource;
    private ObsCoreTxnWriter writer;
    private ObsWriteCounters counters;
    private String traceId;
    private LocalDateTime startTime;

    @BeforeEach
    void setUp() throws Exception {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(URL);
        config.setUsername("healix");
        config.setPassword("healix");
        config.setMaximumPoolSize(2);
        // HikariCP 下限 250ms；设计稿 200ms，IT 使用可创建的最小值
        config.setConnectionTimeout(250);
        config.setInitializationFailTimeout(1_000);
        config.setPoolName("healix-obs-it");
        try {
            dataSource = new HikariDataSource(config);
            try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
                st.executeQuery("SELECT 1 FROM obs_trace_lookup LIMIT 1").close();
            }
        } catch (Exception ex) {
            if (dataSource != null) {
                dataSource.close();
                dataSource = null;
            }
            Assumptions.assumeTrue(false, "MySQL obs tables unavailable: " + ex.getMessage());
        }
        counters = new ObsWriteCounters();
        writer = new ObsCoreTxnWriter(dataSource, new JdbcObsCoreStore(1000), counters);
        traceId = "it" + UUID.randomUUID().toString().replace("-", "").substring(0, 30);
        startTime = LocalDateTime.of(2026, 12, 20, 14, 30, 15, 123_000_000);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (dataSource != null) {
            cleanup(traceId);
            dataSource.close();
        }
    }

    @Test
    void realMysqlNewTraceAtomicAndReplayDoesNotDoubleCount() throws Exception {
        ObsCoreWriteRequest req = request(traceId, "SUCCESS", 250, 3, 4, 7, true);
        assertEquals(CoreTxnOutcome.COMMITTED_NEW, writer.commit(req));
        assertEquals(1L, requestCount());
        assertEquals(CoreTxnOutcome.ALREADY_COMMITTED, writer.commit(req));
        assertEquals(1L, requestCount());
        assertEquals(0L, counters.writeFail());
    }

    @Test
    void realMysqlConcurrentDuplicateCountsOnce() throws Exception {
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch gate = new CountDownLatch(1);
        AtomicInteger neu = new AtomicInteger();
        AtomicInteger already = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        Future<?>[] futures = new Future<?>[threads];
        for (int i = 0; i < threads; i++) {
            futures[i] = pool.submit(() -> {
                gate.await();
                CoreTxnOutcome outcome = writer.commit(request(traceId, "SUCCESS", 180, 1, 1, 2, true));
                switch (outcome) {
                    case COMMITTED_NEW -> neu.incrementAndGet();
                    case ALREADY_COMMITTED -> already.incrementAndGet();
                    case FAILED -> failed.incrementAndGet();
                }
                return null;
            });
        }
        gate.countDown();
        for (Future<?> f : futures) {
            f.get(10, TimeUnit.SECONDS);
        }
        pool.shutdownNow();
        assertEquals(1, neu.get());
        assertEquals(threads - 1, already.get());
        assertEquals(0, failed.get());
        assertEquals(1L, requestCount());
    }

    private long requestCount() throws SQLException {
        String sql = """
                SELECT request_count FROM obs_trace_hourly
                WHERE bucket_start = ? AND tenant_id = ? AND agent_type = ?
                """;
        try (Connection c = dataSource.getConnection();
             PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setTimestamp(1, java.sql.Timestamp.valueOf(startTime.withMinute(0).withSecond(0).withNano(0)));
            ps.setString(2, "tenant-it");
            ps.setString(3, "PATIENT");
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                return rs.getLong(1);
            }
        }
    }

    private void cleanup(String id) throws SQLException {
        try (Connection c = dataSource.getConnection()) {
            c.setAutoCommit(true);
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM obs_agent_trace WHERE trace_id = ?")) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM obs_trace_lookup WHERE trace_id = ?")) {
                ps.setString(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement(
                    "DELETE FROM obs_trace_hourly WHERE tenant_id = 'tenant-it' AND agent_type = 'PATIENT' AND bucket_start = ?")) {
                ps.setTimestamp(1, java.sql.Timestamp.valueOf(startTime.withMinute(0).withSecond(0).withNano(0)));
                ps.executeUpdate();
            }
        }
    }

    private ObsCoreWriteRequest request(
            String id,
            String status,
            long durationMs,
            Integer prompt,
            Integer completion,
            Integer total,
            boolean tokenComplete) {
        return new ObsCoreWriteRequest(
                id,
                "exec-" + id,
                startTime,
                startTime.plusSeconds(1),
                "tenant-it",
                null,
                "PATIENT",
                null,
                null,
                null,
                null,
                null,
                durationMs,
                status,
                null,
                null,
                null,
                false,
                prompt,
                completion,
                total,
                tokenComplete,
                1,
                0,
                null);
    }
}
