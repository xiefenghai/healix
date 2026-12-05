package com.healix.obs.stageio;

import com.healix.agent.observation.stageio.AgentStageIo;
import com.healix.agent.observation.stageio.AgentStageIoRecord;
import com.healix.obs.ObservationWriteSupport;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration
@EnableConfigurationProperties(StageIoProperties.class)
public class StageIoConfig {

    private static final Logger log = LoggerFactory.getLogger(StageIoConfig.class);

    @Bean
    public StageIoBootstrap stageIoBootstrap(
            StageIoProperties properties,
            ObjectProvider<ObservationWriteSupport> writeSupportProvider,
            ObjectProvider<DataSource> dataSourceProvider) {
        AgentStageIo.setLevelSupplier(properties::level);
        if (!properties.isEnabled() || properties.level() == com.healix.agent.observation.stageio.IoCaptureLevel.OFF) {
            log.info("stage-io capture OFF (enabled={}, level={})", properties.isEnabled(), properties.level());
            return new StageIoBootstrap(null);
        }
        DataSource ds = resolveDataSource(writeSupportProvider, dataSourceProvider);
        if (ds == null) {
            log.warn("stage-io level={} but DataSource unavailable; sink not installed", properties.level());
            return new StageIoBootstrap(null);
        }
        StageIoRecorder recorder = new StageIoRecorder(new JdbcStageIoStore(ds));
        AgentStageIo.setSink(recorder);
        log.info("stage-io recorder installed captureLevel={}", properties.level());
        return new StageIoBootstrap(recorder);
    }

    private static DataSource resolveDataSource(
            ObjectProvider<ObservationWriteSupport> writeSupportProvider,
            ObjectProvider<DataSource> dataSourceProvider) {
        ObservationWriteSupport support = writeSupportProvider.getIfAvailable();
        if (support != null
                && support.state() == ObservationWriteSupport.State.READY
                && support.dataSource().isPresent()) {
            return support.dataSource().get();
        }
        return dataSourceProvider.getIfAvailable();
    }

    public static final class StageIoBootstrap {
        private final StageIoRecorder recorder;

        StageIoBootstrap(StageIoRecorder recorder) {
            this.recorder = recorder;
        }

        @PreDestroy
        public void destroy() {
            // 仅关闭本实例 writer；若当前 sink 仍是本 recorder 再摘掉，避免误清其它实例
            if (recorder != null) {
                recorder.close();
                AgentStageIo.setSink(null);
            }
        }
    }
}
