package com.healix.obs.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * 观测库 JDBC 分区维护。DDL 仅使用 {@link ObsPartitionTable} 白名单与校验后的分区名。
 * 不在请求线程调用；语句超时与核心写入的 1s 分开（维护默认 60s）。
 */
public final class JdbcObsPartitionStore implements ObsPartitionStore {

    private static final Logger log = LoggerFactory.getLogger(JdbcObsPartitionStore.class);
    private static final int DEFAULT_DDL_TIMEOUT_SECONDS = 60;

    private final DataSource dataSource;
    private final int statementTimeoutSeconds;

    public JdbcObsPartitionStore(DataSource dataSource) {
        this(dataSource, DEFAULT_DDL_TIMEOUT_SECONDS);
    }

    public JdbcObsPartitionStore(DataSource dataSource, int statementTimeoutSeconds) {
        this.dataSource = Objects.requireNonNull(dataSource, "dataSource");
        this.statementTimeoutSeconds = Math.max(1, statementTimeoutSeconds);
    }

    @Override
    public Set<String> listPartitionNames(ObsPartitionTable table) {
        Objects.requireNonNull(table, "table");
        String sql =
                """
                SELECT PARTITION_NAME
                FROM INFORMATION_SCHEMA.PARTITIONS
                WHERE TABLE_SCHEMA = DATABASE()
                  AND TABLE_NAME = ?
                  AND PARTITION_NAME IS NOT NULL
                """;
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            applyTimeout(ps);
            ps.setString(1, table.tableName());
            try (ResultSet rs = ps.executeQuery()) {
                LinkedHashSet<String> names = new LinkedHashSet<>();
                while (rs.next()) {
                    String name = rs.getString(1);
                    if (name != null) {
                        names.add(name);
                    }
                }
                return Set.copyOf(names);
            }
        } catch (SQLException ex) {
            throw new ObsPartitionSqlException("list partitions failed table=" + table.tableName(), ex);
        }
    }

    @Override
    public boolean addPartition(ObsPartitionTable table, YearMonth month) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(month, "month");
        String part = ObsPartitionNames.partitionName(month);
        ObsPartitionNames.requireValidPartitionName(part);
        Set<String> existing = listPartitionNames(table);
        if (existing.contains(part)) {
            return false;
        }
        String lessThan = ObsPartitionNames.lessThanLiteral(month);
        // 表名/分区名均来自白名单与正则，禁止拼接外部输入
        String ddl = "ALTER TABLE "
                + table.tableName()
                + " ADD PARTITION (PARTITION "
                + part
                + " VALUES LESS THAN ('"
                + lessThan
                + "'))";
        executeDdl(ddl, "ADD PARTITION " + table.tableName() + "." + part);
        return true;
    }

    @Override
    public boolean dropPartition(ObsPartitionTable table, YearMonth month) {
        Objects.requireNonNull(table, "table");
        Objects.requireNonNull(month, "month");
        String part = ObsPartitionNames.partitionName(month);
        ObsPartitionNames.requireValidPartitionName(part);
        Set<String> existing = listPartitionNames(table);
        if (!existing.contains(part)) {
            return false;
        }
        String ddl = "ALTER TABLE " + table.tableName() + " DROP PARTITION " + part;
        executeDdl(ddl, "DROP PARTITION " + table.tableName() + "." + part);
        return true;
    }

    @Override
    public int deleteLookupForMonth(YearMonth month) {
        Objects.requireNonNull(month, "month");
        LocalDateTime start = month.atDay(1).atStartOfDay();
        LocalDateTime end = month.plusMonths(1).atDay(1).atStartOfDay();
        String sql = "DELETE FROM obs_trace_lookup WHERE start_time >= ? AND start_time < ?";
        try (Connection conn = dataSource.getConnection();
                PreparedStatement ps = conn.prepareStatement(sql)) {
            applyTimeout(ps);
            ps.setTimestamp(1, Timestamp.valueOf(start));
            ps.setTimestamp(2, Timestamp.valueOf(end));
            int deleted = ps.executeUpdate();
            if (!conn.getAutoCommit()) {
                conn.commit();
            }
            return deleted;
        } catch (SQLException ex) {
            throw new ObsPartitionSqlException(
                    "delete lookup failed month=" + month, ex);
        }
    }

    private void executeDdl(String ddl, String label) {
        try (Connection conn = dataSource.getConnection();
                Statement st = conn.createStatement()) {
            applyTimeout(st);
            st.execute(ddl);
            log.info("obs partition ddl ok: {}", label);
        } catch (SQLException ex) {
            throw new ObsPartitionSqlException("ddl failed: " + label, ex);
        }
    }

    private void applyTimeout(Statement st) throws SQLException {
        st.setQueryTimeout(statementTimeoutSeconds);
    }

    public static final class ObsPartitionSqlException extends RuntimeException {
        public ObsPartitionSqlException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
