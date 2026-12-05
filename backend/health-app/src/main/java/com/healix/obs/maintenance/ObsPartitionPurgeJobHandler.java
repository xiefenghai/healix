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
public class ObsPartitionPurgeJobHandler implements JobHandler {

    private final ObsMaintenanceSupport maintenanceSupport;

    @Override
    public String jobCode() {
        return JobCatalog.OBS_PARTITION_PURGE;
    }

    @Override
    public JobResult execute(JobContext ctx) {
        if (!maintenanceSupport.ready()) {
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("skipped", true);
            detail.put("reason", maintenanceSupport.notReadyReason());
            log.info("OBS_PARTITION_PURGE skipped: obs write support not ready ({})",
                    maintenanceSupport.notReadyReason());
            return JobResult.of("观测写入未就绪，跳过分区清理", detail);
        }
        ObsPartitionPurgeService.PurgeResult result = maintenanceSupport.purgeService().purgeAll();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put(
                "rawMonthsConsidered",
                result.rawMonthsConsidered().stream().map(Object::toString).toList());
        detail.put("partitionsDropped", result.partitionsDropped());
        detail.put("skippedMissing", result.skippedMissing());
        detail.put("lookupRowsDeleted", result.lookupRowsDeleted());
        detail.put("actions", result.actions());
        detail.put("failures", result.failures());
        detail.put("ok", result.ok());
        String summary = "清理分区：DROP " + result.partitionsDropped()
                + "，Lookup 删除 " + result.lookupRowsDeleted()
                + " 行，失败 " + result.failures().size();
        log.info("OBS_PARTITION_PURGE done: {}", summary);
        if (!result.ok()) {
            // 失败不得记为成功：抛出让 JobScheduler 记 FAILED
            throw new IllegalStateException(summary + "；详见 failures");
        }
        return JobResult.of(summary, detail);
    }
}
