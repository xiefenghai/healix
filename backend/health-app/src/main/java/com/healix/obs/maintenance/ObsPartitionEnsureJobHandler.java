package com.healix.obs.maintenance;

import com.healix.core.job.catalog.JobCatalog;
import com.healix.core.job.handler.JobContext;
import com.healix.core.job.handler.JobHandler;
import com.healix.core.job.handler.JobResult;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class ObsPartitionEnsureJobHandler implements JobHandler {

    private final ObsMaintenanceSupport maintenanceSupport;

    @Override
    public String jobCode() {
        return JobCatalog.OBS_PARTITION_ENSURE;
    }

    @Override
    public JobResult execute(JobContext ctx) {
        if (!maintenanceSupport.ready()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("skipped", true);
            detail.put("reason", maintenanceSupport.notReadyReason());
            log.info("OBS_PARTITION_ENSURE skipped: obs write support not ready ({})",
                    maintenanceSupport.notReadyReason());
            return JobResult.of("观测写入未就绪，跳过分区创建", detail);
        }
        ObsPartitionEnsureService.EnsureResult result = maintenanceSupport.ensureService().ensureAll();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("neededMonths", result.neededMonths().stream().map(Object::toString).toList());
        detail.put("added", result.added());
        detail.put("skippedExisting", result.skippedExisting());
        detail.put("actions", result.actions());
        detail.put("failures", result.failures());
        detail.put("ok", result.ok());
        String summary = "补齐分区：新增 " + result.added() + "，已存在跳过 " + result.skippedExisting()
                + "，失败 " + result.failures().size();
        log.info("OBS_PARTITION_ENSURE done: {}", summary);
        if (!result.ok()) {
            throw new IllegalStateException(summary + "；详见 failures");
        }
        return JobResult.of(summary, detail);
    }
}
