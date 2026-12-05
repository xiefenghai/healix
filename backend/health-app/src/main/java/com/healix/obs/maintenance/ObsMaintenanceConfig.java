package com.healix.obs.maintenance;

import com.healix.core.job.support.JobCronSupport;
import com.healix.obs.ObservationWriteSupport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ObsMaintenanceConfig {

    @Bean
    public ObsMaintenanceSupport obsMaintenanceSupport(ObservationWriteSupport writeSupport) {
        return new ObsMaintenanceSupport(writeSupport, Clock.system(JobCronSupport.ZONE));
    }
}
