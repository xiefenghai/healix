package com.healix.obs;

import com.healix.obs.core.JdbcObsCoreStore;
import com.healix.obs.core.ObsCoreTxnWriter;
import com.healix.obs.core.PendingCoreTxnHandler;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 独立观测连接池。与业务 {@code spring.datasource} 分离；失败不阻断启动。
 */
@Configuration
@EnableConfigurationProperties(ObservationProperties.class)
public class ObservationInfraConfig {

    private static final Logger log = LoggerFactory.getLogger(ObservationInfraConfig.class);

    @Bean(destroyMethod = "close")
    public ObservationWriteSupport observationWriteSupport(ObservationProperties properties) {
        if (!properties.isEnabled()) {
            log.info("healix.obs.enabled=false，跳过观测连接池初始化");
            return ObservationWriteSupport.disabled();
        }

        ObservationProperties.Datasource dsProps = properties.getDatasource();
        if (dsProps.getUrl() == null || dsProps.getUrl().isBlank()) {
            log.warn("healix.obs.enabled=true 但 datasource.url 为空，观测写入降级");
            return ObservationWriteSupport.degraded("missing jdbc url");
        }

        try {
            HikariConfig config = new HikariConfig();
            config.setPoolName("healix-obs");
            config.setJdbcUrl(dsProps.getUrl());
            config.setUsername(dsProps.getUsername());
            config.setPassword(dsProps.getPassword());
            config.setDriverClassName(dsProps.getDriverClassName());
            config.setMaximumPoolSize(dsProps.getMaximumPoolSize());
            config.setMinimumIdle(0);
            // HikariCP 要求 connectionTimeout >= 250ms；设计稿为 200ms。
            // 低于 250 时抬到 250 并打警告，配置项默认值仍保持 200 以贴合设计语义。
            long connectionTimeoutMs = dsProps.getConnectionTimeoutMs();
            if (connectionTimeoutMs > 0L && connectionTimeoutMs < 250L) {
                log.warn(
                        "healix.obs.datasource.connection-timeout-ms={} 低于 HikariCP 下限 250ms，实际使用 250ms",
                        connectionTimeoutMs);
                connectionTimeoutMs = 250L;
            }
            config.setConnectionTimeout(connectionTimeoutMs);
            // 快速失败：初始化连不上则降级，不拖垮业务启动
            config.setInitializationFailTimeout(1_000L);
            config.setAutoCommit(false);

            HikariDataSource dataSource = new HikariDataSource(config);
            ObsWriteCounters counters = new ObsWriteCounters();
            JdbcObsCoreStore store = new JdbcObsCoreStore(dsProps.getStatementTimeoutMs());
            ObsCoreTxnWriter writer = new ObsCoreTxnWriter(dataSource, store, counters);
            PendingCoreTxnHandler handler = new PendingCoreTxnHandler(writer);
            log.info(
                    "观测连接池已就绪 maxPool={} connectionTimeoutMs={} statementTimeoutMs={}",
                    dsProps.getMaximumPoolSize(),
                    dsProps.getConnectionTimeoutMs(),
                    dsProps.getStatementTimeoutMs());
            return ObservationWriteSupport.ready(dataSource, writer, handler, counters);
        } catch (Exception ex) {
            log.error("观测连接池初始化失败，业务服务继续启动；观测写入降级", ex);
            return ObservationWriteSupport.degraded(ex.getMessage());
        }
    }
}
