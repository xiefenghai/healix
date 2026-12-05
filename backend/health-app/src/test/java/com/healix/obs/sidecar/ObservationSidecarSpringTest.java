package com.healix.obs.sidecar;

import com.healix.agent.harness.AgentExecutionLog;
import com.healix.core.patient.domain.PatientOrgMembership;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;
import com.healix.obs.ObservationInfraConfig;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.attribution.PatientOrgMembershipTenantLookup;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实 Spring ApplicationContext 装配（非手动 new 全链路）。
 * 不启动完整 HealixApplication / 业务库；类别：Spring ApplicationContext 测试。
 */
class ObservationSidecarSpringTest {

    private AnnotationConfigApplicationContext ctx;

    @AfterEach
    void tearDown() {
        if (ctx != null) {
            ctx.close();
        }
        AgentExecutionLog.setObserver(null);
    }

    @Test
    void disabledContextStartsWithoutPoolOrSidecar() {
        ctx = refresh(disabledProps());
        ObservationWriteSupport support = ctx.getBean(ObservationWriteSupport.class);
        ObservationRuntime runtime = ctx.getBean(ObservationRuntime.class);
        assertEquals(ObservationWriteSupport.State.DISABLED, support.state());
        assertFalse(support.poolCreated());
        assertEquals(ObservationRuntime.State.DISABLED, runtime.state());
        assertTrue(runtime.pipeline().isEmpty());
        assertNull(AgentExecutionLog.getObserver());
        assertNotNull(ctx.getBean(PatientOrgMembershipMapper.class));
    }

    @Test
    void enabledWithoutUrlDegradesAndDoesNotInstallSidecar() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl("");
        ctx = refresh(props);

        ObservationWriteSupport support = ctx.getBean(ObservationWriteSupport.class);
        ObservationRuntime runtime = ctx.getBean(ObservationRuntime.class);
        assertEquals(ObservationWriteSupport.State.DEGRADED, support.state());
        assertEquals(ObservationRuntime.State.DEGRADED, runtime.state());
        assertNull(AgentExecutionLog.getObserver());
    }

    @Test
    void enabledWithBadHostDegradesWithoutBlockingContext() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl("jdbc:mysql://127.0.0.1:1/no_such_obs");
        props.getDatasource().setUsername("healix");
        props.getDatasource().setPassword("healix");
        ctx = refresh(props);

        assertNotNull(ctx.getBean(ObservationWriteSupport.class));
        assertEquals(ObservationRuntime.State.DEGRADED, ctx.getBean(ObservationRuntime.class).state());
    }

    @Test
    void enabledReadyWhenMysqlAvailableInstallsSidecarAndAttribution() {
        ObservationProperties props = readyProps();
        ObservationWriteSupport probe = new ObservationInfraConfig().observationWriteSupport(props);
        if (probe.state() != ObservationWriteSupport.State.READY) {
            probe.close();
            // 环境无 MySQL：跳过 ACTIVE 装配断言，不宣称生产池已验收
            return;
        }
        probe.close();

        ctx = refresh(props);
        ObservationWriteSupport support = ctx.getBean(ObservationWriteSupport.class);
        ObservationRuntime runtime = ctx.getBean(ObservationRuntime.class);
        assertEquals(ObservationWriteSupport.State.READY, support.state());
        assertTrue(support.poolCreated());
        assertEquals(ObservationRuntime.State.ACTIVE, runtime.state());
        assertTrue(runtime.pipeline().isPresent());
        assertTrue(runtime.attribution().isPresent());
        assertInstanceOf(ObservationSidecar.class, AgentExecutionLog.getObserver());

        PatientOrgMembershipMapper mapper = ctx.getBean(PatientOrgMembershipMapper.class);
        assertTrue(new PatientOrgMembershipTenantLookup(mapper)
                .listActiveTenantIdsByPeople("x")
                .isEmpty());
        // 观测池与 Mapper stub 隔离：池对象存在且最大连接按观测配置
        assertEquals(2, support.maximumPoolSize().orElseThrow());
    }

    private AnnotationConfigApplicationContext refresh(ObservationProperties props) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean(ObservationProperties.class, () -> props);
        context.register(ObsSpringHarnessConfig.class);
        context.refresh();
        return context;
    }

    private static ObservationProperties disabledProps() {
        ObservationProperties p = new ObservationProperties();
        p.setEnabled(false);
        return p;
    }

    private static ObservationProperties readyProps() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl(
                "jdbc:mysql://127.0.0.1:3306/healix?useUnicode=true&characterEncoding=utf8"
                        + "&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false");
        props.getDatasource().setUsername("healix");
        props.getDatasource().setPassword("healix");
        props.getDatasource().setMaximumPoolSize(2);
        props.getDatasource().setConnectionTimeoutMs(200);
        props.getDatasource().setStatementTimeoutMs(1000);
        return props;
    }

    /**
     * 镜像生产装配：WriteSupport + Runtime + 业务 Membership Mapper stub。
     * 不引入 {@code @EnableConfigurationProperties}，避免重复 ObservationProperties Bean。
     */
    @Configuration
    static class ObsSpringHarnessConfig {

        @Bean(destroyMethod = "close")
        ObservationWriteSupport observationWriteSupport(ObservationProperties properties) {
            return new ObservationInfraConfig().observationWriteSupport(properties);
        }

        @Bean(destroyMethod = "close")
        ObservationRuntime observationRuntime(
                ObservationProperties properties,
                ObservationWriteSupport writeSupport,
                ObjectProvider<PatientOrgMembershipMapper> membershipMapper) {
            return ObservationRuntime.bootstrap(properties, writeSupport, membershipMapper.getIfAvailable());
        }

        @Bean
        PatientOrgMembershipMapper patientOrgMembershipMapper() {
            return new PatientOrgMembershipMapper() {
                @Override
                public PatientOrgMembership findByOrgAndPeople(String orgId, String peopleId) {
                    return null;
                }

                @Override
                public List<PatientOrgMembership> listActiveByPeople(String peopleId) {
                    return List.of();
                }

                @Override
                public List<PatientOrgMembership> listActiveByOrg(String orgId) {
                    return List.of();
                }

                @Override
                public int countActiveByOrg(String orgId) {
                    return 0;
                }

                @Override
                public int countActiveInTenant(String peopleId, String tenantId) {
                    return 0;
                }

                @Override
                public int insert(PatientOrgMembership membership) {
                    return 0;
                }

                @Override
                public int markLeft(String id, LocalDateTime leftAt) {
                    return 0;
                }

                @Override
                public int markActive(String id, LocalDateTime joinedAt, String invitedByStaffId) {
                    return 0;
                }
            };
        }
    }
}
