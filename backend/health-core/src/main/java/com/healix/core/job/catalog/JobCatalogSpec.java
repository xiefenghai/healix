package com.healix.core.job.catalog;

/**
 * @param seedEnabled 首次入库时的默认启用状态。观测维护类任务必须为 false，防止未授权自动 DROP。
 */
public record JobCatalogSpec(
        String jobCode,
        String displayName,
        String description,
        String defaultCron,
        String defaultParamsJson,
        boolean seedEnabled) {

    /** 业务任务默认启用。 */
    public JobCatalogSpec(
            String jobCode,
            String displayName,
            String description,
            String defaultCron,
            String defaultParamsJson) {
        this(jobCode, displayName, description, defaultCron, defaultParamsJson, true);
    }
}
