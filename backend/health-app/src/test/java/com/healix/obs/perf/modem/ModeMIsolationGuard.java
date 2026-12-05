package com.healix.obs.perf.modem;

import javax.sql.DataSource;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Mode-M 隔离守卫：检测到外部 JDBC / 生产资源意图时立即失败。
 *
 * <p>不读取、不修改生产 {@code application.yml}；不建立网络连接。
 * Mode-M <strong>从不</strong>把 ambient {@code SPRING_DATASOURCE_URL} 接到 Pipeline；
 * 若该变量含生产标记，或 Mode-M 专用外部连接键被设置，则启动失败。
 */
public final class ModeMIsolationGuard {

    static final String PROP_JDBC_URL = "healix.perf.modem.jdbc-url";
    static final String PROP_REDIS_URL = "healix.perf.modem.redis-url";
    static final String PROP_KAFKA = "healix.perf.modem.kafka-bootstrap";
    static final String PROP_TARGET = "healix.perf.modem.target";
    static final String ENV_JDBC_URL = "HEALIX_PERF_MODEM_JDBC_URL";
    static final String ENV_REDIS_URL = "HEALIX_PERF_MODEM_REDIS_URL";
    static final String ENV_KAFKA = "HEALIX_PERF_MODEM_KAFKA_BOOTSTRAP";
    static final String ENV_TARGET = "HEALIX_PERF_MODEM_TARGET";

    private static final Pattern JDBC_SCHEME = Pattern.compile("(?i)jdbc:");

    private static final String[] PRODUCTION_MARKERS = {
            "healixapp.com",
            "115.159.",
            "/opt/healix",
            "healix-mysql",
            "healix-redis",
            "healix-backend"
    };

    private ModeMIsolationGuard() {}

    /** 使用进程环境与系统属性做隔离断言。 */
    public static void assertIsolated() {
        assertIsolated(System::getenv, System::getProperty);
    }

    /**
     * @param env 环境变量读取（测试可注入）
     * @param prop 系统属性读取（测试可注入）
     */
    public static void assertIsolated(
            Function<String, String> env, Function<String, String> prop) {
        Objects.requireNonNull(env, "env");
        Objects.requireNonNull(prop, "prop");

        // Mode-M 专用外部连接键：一旦出现（任意值）即视为试图突破内存隔离
        rejectIfPresent("env", ENV_JDBC_URL, env.apply(ENV_JDBC_URL));
        rejectIfPresent("prop", PROP_JDBC_URL, prop.apply(PROP_JDBC_URL));
        rejectIfPresent("env", ENV_REDIS_URL, env.apply(ENV_REDIS_URL));
        rejectIfPresent("prop", PROP_REDIS_URL, prop.apply(PROP_REDIS_URL));
        rejectIfPresent("env", ENV_KAFKA, env.apply(ENV_KAFKA));
        rejectIfPresent("prop", PROP_KAFKA, prop.apply(PROP_KAFKA));

        rejectProductionTarget("env", ENV_TARGET, env.apply(ENV_TARGET));
        rejectProductionTarget("prop", PROP_TARGET, prop.apply(PROP_TARGET));

        // ambient 连接串：仅当含生产标记时失败（Mode-M 不会使用它们接线）
        rejectProductionMarkers("env:HEALIX_OBS_JDBC_URL", env.apply("HEALIX_OBS_JDBC_URL"));
        rejectProductionMarkers("env:SPRING_DATASOURCE_URL", env.apply("SPRING_DATASOURCE_URL"));
        rejectProductionMarkers("env:REDIS_HOST", env.apply("REDIS_HOST"));
        rejectProductionMarkers("env:REDIS_URL", env.apply("REDIS_URL"));
        rejectProductionMarkers("prop:spring.datasource.url", prop.apply("spring.datasource.url"));
        rejectProductionMarkers("prop:healix.obs.datasource.url", prop.apply("healix.obs.datasource.url"));
    }

    /** 确认 Mode-M 只接线内存/空壳 DataSource，拒绝 Hikari 等外部池。 */
    public static void assertMemoryDataSource(String role, DataSource dataSource) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(dataSource, "dataSource");
        String name = dataSource.getClass().getName();
        if (name.startsWith("com.zaxxer.hikari.")
                || name.contains("MysqlDataSource")
                || name.contains("MariaDbDataSource")
                || name.contains("PGSimpleDataSource")) {
            throw new ModeMIsolationViolation(
                    "Mode-M 拒绝外部 DataSource role=" + role + " type=" + name);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        boolean allowed =
                lower.contains("inmemory")
                        || lower.contains("noop")
                        || name.startsWith("com.healix.obs.core.InMemoryObsCoreStore")
                        || name.startsWith("com.healix.obs.detail.NoopDataSource");
        if (!allowed) {
            throw new ModeMIsolationViolation(
                    "Mode-M 仅允许 InMemory/Noop DataSource role=" + role + " type=" + name);
        }
        // 防御：类名合规但仍暴露 JDBC URL 的自定义包装（若实现 getUrl）
        try {
            var method = dataSource.getClass().getMethod("getUrl");
            Object url = method.invoke(dataSource);
            if (url != null) {
                String s = String.valueOf(url);
                if (JDBC_SCHEME.matcher(s).find()) {
                    throw new ModeMIsolationViolation(
                            "Mode-M DataSource 暴露外部 JDBC role=" + role + " url=" + redact(s));
                }
                rejectProductionMarkers("datasource:" + role + ".url", s);
            }
        } catch (ModeMIsolationViolation ex) {
            throw ex;
        } catch (ReflectiveOperationException ignored) {
            // 无 getUrl 则跳过
        }
    }

    private static void rejectIfPresent(String source, String key, String value) {
        if (value != null && !value.isBlank()) {
            throw new ModeMIsolationViolation(
                    "Mode-M 禁止外部资源配置 " + source + ":" + key + " value=" + redact(value));
        }
    }

    private static void rejectProductionTarget(String source, String key, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        String v = value.trim().toLowerCase(Locale.ROOT);
        if (v.equals("production") || v.equals("prod") || v.contains("production")) {
            throw new ModeMIsolationViolation(
                    "Mode-M 禁止指向生产 target " + source + ":" + key + "=" + value.trim());
        }
        if (JDBC_SCHEME.matcher(value).find()) {
            throw new ModeMIsolationViolation(
                    "Mode-M target 含 JDBC " + source + ":" + key + " value=" + redact(value));
        }
        rejectProductionMarkers(source + ":" + key, value);
    }

    private static void rejectProductionMarkers(String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        String lower = value.toLowerCase(Locale.ROOT);
        for (String marker : PRODUCTION_MARKERS) {
            if (lower.contains(marker.toLowerCase(Locale.ROOT))) {
                throw new ModeMIsolationViolation(
                        "Mode-M 检测到生产资源标记 " + label + " marker=" + marker
                                + " value=" + redact(value));
            }
        }
    }

    private static String redact(String value) {
        if (value.length() <= 64) {
            return value;
        }
        return value.substring(0, 61) + "...";
    }
}
