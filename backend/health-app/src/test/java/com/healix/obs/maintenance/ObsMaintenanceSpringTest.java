package com.healix.obs.maintenance;

import com.healix.core.job.catalog.JobCatalog;
import com.healix.core.job.handler.JobHandler;
import com.healix.core.job.handler.JobHandlerRegistry;
import com.healix.obs.ObservationInfraConfig;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Spring ApplicationContext：维护 Bean 与 Job Handler 注册。非真实 DDL。 */
class ObsMaintenanceSpringTest {

    private AnnotationConfigApplicationContext ctx;

    @AfterEach
    void tearDown() {
        if (ctx != null) {
            ctx.close();
        }
    }

    @Test
    void disabledObsStillRegistersHandlersAndSkipsWork() {
        ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean(ObservationProperties.class, () -> {
            ObservationProperties p = new ObservationProperties();
            p.setEnabled(false);
            return p;
        });
        ctx.register(ObsSpringConfig.class);
        ctx.refresh();

        ObservationWriteSupport support = ctx.getBean(ObservationWriteSupport.class);
        assertEquals(ObservationWriteSupport.State.DISABLED, support.state());

        JobHandlerRegistry registry = ctx.getBean(JobHandlerRegistry.class);
        assertTrue(registry.find(JobCatalog.OBS_PARTITION_ENSURE).isPresent());
        assertTrue(registry.find(JobCatalog.OBS_PARTITION_PURGE).isPresent());

        ObsMaintenanceSupport maint = ctx.getBean(ObsMaintenanceSupport.class);
        assertFalse(maint.ready());
    }

    @Test
    void catalogSeedsObsJobsDisabledByDefault() {
        var ensure = new JobCatalog().find(JobCatalog.OBS_PARTITION_ENSURE).orElseThrow();
        var purge = new JobCatalog().find(JobCatalog.OBS_PARTITION_PURGE).orElseThrow();
        assertFalse(ensure.seedEnabled());
        assertFalse(purge.seedEnabled());
    }

    @Configuration
    static class ObsSpringConfig {
        @Bean(destroyMethod = "close")
        ObservationWriteSupport observationWriteSupport(ObservationProperties properties) {
            return new ObservationInfraConfig().observationWriteSupport(properties);
        }

        @Bean
        ObsMaintenanceSupport obsMaintenanceSupport(ObservationWriteSupport writeSupport) {
            return new ObsMaintenanceSupport(writeSupport, Clock.systemUTC());
        }

        @Bean
        ObsPartitionEnsureJobHandler obsPartitionEnsureJobHandler(ObsMaintenanceSupport support) {
            return new ObsPartitionEnsureJobHandler(support);
        }

        @Bean
        ObsPartitionPurgeJobHandler obsPartitionPurgeJobHandler(ObsMaintenanceSupport support) {
            return new ObsPartitionPurgeJobHandler(support);
        }

        @Bean
        JobHandlerRegistry jobHandlerRegistry(List<JobHandler> handlers) {
            return new JobHandlerRegistry(handlers);
        }
    }
}
