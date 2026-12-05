package com.healix.obs;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 观测平台配置。默认关闭；关闭时不创建观测连接池。
 *
 * <p>配置前缀 {@code healix.obs}，不引入新的业务配置体系。
 */
@ConfigurationProperties(prefix = "healix.obs")
public class ObservationProperties {

    /** 采集总开关。false 时不建队列、不建观测池（本批仅控制池与写入器）。 */
    private boolean enabled = false;

    private final Datasource datasource = new Datasource();

    /** D13：成功明细 Bounded Full Attempt；与 {@link #enabled} 独立；默认 OFF。 */
    private final SuccessDetail successDetail = new SuccessDetail();

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Datasource getDatasource() {
        return datasource;
    }

    public SuccessDetail getSuccessDetail() {
        return successDetail;
    }

    /**
     * D13 成功明细采集开关配置。
     *
     * <p>不复用 {@code healix.obs.enabled}。默认 false（NeverSample 等价）。
     * 生产不得开启；仅允许受控测试环境验证。
     */
    public static class SuccessDetail {
        /**
         * D13 Bounded Full Attempt。true=尝试入队成功 Model/Tool 明细；false=NeverSample。
         */
        private boolean boundedFullAttempt = false;

        public boolean isBoundedFullAttempt() {
            return boundedFullAttempt;
        }

        public void setBoundedFullAttempt(boolean boundedFullAttempt) {
            this.boundedFullAttempt = boundedFullAttempt;
        }
    }

    public static class Datasource {
        /** 观测库 JDBC URL；可与业务库同实例，但必须使用独立连接池。 */
        private String url = "";

        private String username = "";

        private String password = "";

        private String driverClassName = "com.mysql.cj.jdbc.Driver";

        /** 最大连接数。设计默认 2。 */
        private int maximumPoolSize = 2;

        /** 获取连接等待（毫秒）。设计默认 200。 */
        private long connectionTimeoutMs = 200L;

        /** Statement 超时（毫秒）。设计默认 1000；JDBC setQueryTimeout 以秒计，向上取整。 */
        private int statementTimeoutMs = 1000;

        public String getUrl() {
            return url;
        }

        public void setUrl(String url) {
            this.url = url;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public String getDriverClassName() {
            return driverClassName;
        }

        public void setDriverClassName(String driverClassName) {
            this.driverClassName = driverClassName;
        }

        public int getMaximumPoolSize() {
            return maximumPoolSize;
        }

        public void setMaximumPoolSize(int maximumPoolSize) {
            this.maximumPoolSize = maximumPoolSize;
        }

        public long getConnectionTimeoutMs() {
            return connectionTimeoutMs;
        }

        public void setConnectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
        }

        public int getStatementTimeoutMs() {
            return statementTimeoutMs;
        }

        public void setStatementTimeoutMs(int statementTimeoutMs) {
            this.statementTimeoutMs = statementTimeoutMs;
        }
    }
}
