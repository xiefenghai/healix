package com.healix.obs.perf.modem;

import com.healix.obs.core.InMemoryObsCoreStore;
import com.healix.obs.core.InMemoryObsCoreStore.InMemoryDataSource;
import com.healix.obs.detail.NoopDataSource;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ModeMIsolationGuardTest {

    @Test
    void cleanEnvPasses() {
        Map<String, String> env = new HashMap<>();
        Map<String, String> prop = new HashMap<>();
        assertDoesNotThrow(() -> ModeMIsolationGuard.assertIsolated(env::get, prop::get));
    }

    @Test
    void localhostAmbientDatasourceDoesNotBlockModeM() {
        Map<String, String> env = new HashMap<>();
        env.put("SPRING_DATASOURCE_URL", "jdbc:mysql://127.0.0.1:3306/healix");
        Map<String, String> prop = new HashMap<>();
        assertDoesNotThrow(() -> ModeMIsolationGuard.assertIsolated(env::get, prop::get));
    }

    @Test
    void modeMJdbcEnvFailsImmediately() {
        Map<String, String> env = Map.of(
                ModeMIsolationGuard.ENV_JDBC_URL,
                "jdbc:mysql://127.0.0.1:3306/healix_perf");
        ModeMIsolationViolation ex = assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(env::get, k -> null));
        assertTrue(ex.getMessage().contains(ModeMIsolationGuard.ENV_JDBC_URL));
    }

    @Test
    void modeMRedisPropFailsImmediately() {
        Map<String, String> prop = Map.of(
                ModeMIsolationGuard.PROP_REDIS_URL, "redis://127.0.0.1:6379");
        assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(k -> null, prop::get));
    }

    @Test
    void modeMKafkaFailsImmediately() {
        Map<String, String> env = Map.of(
                ModeMIsolationGuard.ENV_KAFKA, "localhost:9092");
        assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(env::get, k -> null));
    }

    @Test
    void productionTargetFails() {
        Map<String, String> prop = Map.of(ModeMIsolationGuard.PROP_TARGET, "production");
        ModeMIsolationViolation ex = assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(k -> null, prop::get));
        assertTrue(ex.getMessage().contains("生产"));
    }

    @Test
    void productionHostInAmbientObsUrlFails() {
        Map<String, String> env = Map.of(
                "HEALIX_OBS_JDBC_URL",
                "jdbc:mysql://db.healixapp.com:3306/healix");
        assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(env::get, k -> null));
    }

    @Test
    void productionIpMarkerFails() {
        Map<String, String> env = Map.of(
                "SPRING_DATASOURCE_URL",
                "jdbc:mysql://115.159.102.24:3306/healix");
        assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertIsolated(env::get, k -> null));
    }

    @Test
    void memoryAndNoopDataSourcesAllowed() {
        assertDoesNotThrow(() -> ModeMIsolationGuard.assertMemoryDataSource(
                "core", new InMemoryDataSource(new InMemoryObsCoreStore())));
        assertDoesNotThrow(() -> ModeMIsolationGuard.assertMemoryDataSource(
                "detail", new NoopDataSource()));
    }

    @Test
    void externalLookingDataSourceRejected() {
        DataSource fake = new ExternalLookingDataSource();
        ModeMIsolationViolation ex = assertThrows(
                ModeMIsolationViolation.class,
                () -> ModeMIsolationGuard.assertMemoryDataSource("core", fake));
        assertTrue(ex.getMessage().contains("InMemory/Noop") || ex.getMessage().contains("拒绝"));
    }

    /** 名称不含 inmemory/noop，用于触发类型拒绝。 */
    private static final class ExternalLookingDataSource implements DataSource {
        @Override
        public Connection getConnection() {
            throw new UnsupportedOperationException("must not connect");
        }

        @Override
        public Connection getConnection(String username, String password) {
            return getConnection();
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("unwrap");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
