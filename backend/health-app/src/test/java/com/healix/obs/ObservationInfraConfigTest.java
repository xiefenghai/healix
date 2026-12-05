package com.healix.obs;

import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservationInfraConfigTest {

    @Test
    void disabledDoesNotCreatePool() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(false);
        props.getDatasource().setUrl("jdbc:mysql://127.0.0.1:3306/healix");
        ObservationWriteSupport support = new ObservationInfraConfig().observationWriteSupport(props);
        assertEquals(ObservationWriteSupport.State.DISABLED, support.state());
        assertFalse(support.poolCreated());
        assertTrue(support.writer().isEmpty());
    }

    @Test
    void missingUrlDegradesWithoutThrowing() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl("");
        ObservationWriteSupport support = new ObservationInfraConfig().observationWriteSupport(props);
        assertEquals(ObservationWriteSupport.State.DEGRADED, support.state());
        assertFalse(support.poolCreated());
    }

    @Test
    void badHostDegradesAndLeavesBusinessUnaffected() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl("jdbc:mysql://127.0.0.1:1/no_such_obs_db");
        props.getDatasource().setUsername("healix");
        props.getDatasource().setPassword("healix");
        props.getDatasource().setMaximumPoolSize(2);
        props.getDatasource().setConnectionTimeoutMs(200);
        ObservationWriteSupport support = new ObservationInfraConfig().observationWriteSupport(props);
        assertEquals(ObservationWriteSupport.State.DEGRADED, support.state());
        assertFalse(support.poolCreated());
        assertTrue(support.degradeReason().isPresent());
    }

    @Test
    void readyPoolUsesConfiguredLimitsAndIsNotPrimaryBeanReuse() {
        ObservationProperties props = new ObservationProperties();
        props.setEnabled(true);
        props.getDatasource().setUrl("jdbc:mysql://127.0.0.1:3306/healix?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false");
        props.getDatasource().setUsername("healix");
        props.getDatasource().setPassword("healix");
        props.getDatasource().setMaximumPoolSize(2);
        props.getDatasource().setConnectionTimeoutMs(200);
        props.getDatasource().setStatementTimeoutMs(1000);

        ObservationWriteSupport support = new ObservationInfraConfig().observationWriteSupport(props);
        if (support.state() != ObservationWriteSupport.State.READY) {
            // 环境无 MySQL 时本用例降级为跳过断言，不宣称池参数已在本机验收
            assertEquals(ObservationWriteSupport.State.DEGRADED, support.state());
            return;
        }
        try {
            assertTrue(support.poolCreated());
            assertEquals(2, support.maximumPoolSize().orElseThrow());
            // 配置请求 200ms，HikariCP 下限抬到 250ms
            assertEquals(250L, support.connectionTimeoutMs().orElseThrow());
            HikariDataSource obs = (HikariDataSource) support.dataSource().orElseThrow();
            HikariDataSource businessLike = new HikariDataSource();
            businessLike.setJdbcUrl(props.getDatasource().getUrl());
            businessLike.setUsername(props.getDatasource().getUsername());
            businessLike.setPassword(props.getDatasource().getPassword());
            businessLike.setMaximumPoolSize(10);
            try {
                assertNotSame(businessLike, obs);
                assertEquals(2, obs.getMaximumPoolSize());
                assertEquals(250L, obs.getConnectionTimeout());
            } finally {
                businessLike.close();
            }
        } finally {
            support.close();
        }
    }
}
