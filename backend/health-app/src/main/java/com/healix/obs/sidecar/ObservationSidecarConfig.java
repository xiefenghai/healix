package com.healix.obs.sidecar;

import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 观测 Sidecar / Pipeline / Attribution 的 Spring 装配。
 * 依赖 {@link ObservationWriteSupport}；关闭或降级时不安装旁路。
 */
@Configuration
public class ObservationSidecarConfig {

    @Bean(destroyMethod = "close")
    public ObservationRuntime observationRuntime(
            ObservationProperties properties,
            ObservationWriteSupport writeSupport,
            ObjectProvider<PatientOrgMembershipMapper> membershipMapper) {
        return ObservationRuntime.bootstrap(properties, writeSupport, membershipMapper.getIfAvailable());
    }
}
