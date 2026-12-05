package com.healix.obs.maintenance;

import com.healix.agent.observation.ObservationLimits;
import com.healix.agent.observation.RetentionPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 整月分区清理 + Lookup 同步删除。
 *
 * <p>顺序（每个到期原始月）：先对各原始分区表 {@code DROP PARTITION}，再
 * {@code DELETE} 该月 Lookup。小时表单独按 N=180 清理，不删 Lookup。
 *
 * <p>证明不会提前删除有效 Trace：仅当 {@link RetentionPolicy#mayDrop} 为 true
 * （{@code now >= 下月1日 00:00 + N×24h}）才进入候选；Lookup 与原始分区共用 N=30。
 * DROP 失败则不删该月 Lookup；Lookup 失败记失败并可在下次任务重试（DROP 幂等跳过）。
 */
public final class ObsPartitionPurgeService {

    private static final Logger log = LoggerFactory.getLogger(ObsPartitionPurgeService.class);

    private final ObsPartitionStore store;
    private final Clock clock;

    public ObsPartitionPurgeService(ObsPartitionStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public PurgeResult purgeAll() {
        Instant now = clock.instant();
        ZoneId zone = clock.getZone();
        int dropped = 0;
        int skippedMissing = 0;
        int lookupDeleted = 0;
        List<Map<String, Object>> actions = new ArrayList<>();
        List<Map<String, Object>> failures = new ArrayList<>();

        // --- 原始表 + Lookup（N=30）---
        Set<YearMonth> rawMonthsUnion = new java.util.TreeSet<>();
        for (ObsPartitionTable table : ObsPartitionTable.values()) {
            if (table.retentionKind() != ObsPartitionTable.RetentionKind.RAW) {
                continue;
            }
            try {
                rawMonthsUnion.addAll(ObsPartitionPlanner.parseExistingMonths(store.listPartitionNames(table)));
            } catch (RuntimeException ex) {
                failures.add(failure(table, null, "LIST", ex));
                log.warn("obs purge list failed table={}", table.tableName(), ex);
            }
        }
        List<YearMonth> rawDroppable =
                ObsPartitionPlanner.droppableMonths(now, zone, rawMonthsUnion, ObsPartitionTable.RetentionKind.RAW);

        for (YearMonth month : rawDroppable) {
            boolean allDropsOk = true;
            for (ObsPartitionTable table : ObsPartitionTable.values()) {
                if (table.retentionKind() != ObsPartitionTable.RetentionKind.RAW) {
                    continue;
                }
                try {
                    Set<YearMonth> existing =
                            ObsPartitionPlanner.parseExistingMonths(store.listPartitionNames(table));
                    if (!existing.contains(month)) {
                        skippedMissing++;
                        actions.add(action(table, month, "SKIPPED_MISSING"));
                        continue;
                    }
                    if (!RetentionPolicy.mayDrop(
                            now, month, ObsPartitionPlanner.retentionDays(table.retentionKind()), zone)) {
                        // 双重闸门：planner 已筛，此处防时钟回拨/误用
                        failures.add(failure(table, month, "NOT_DUE", new IllegalStateException("not due")));
                        allDropsOk = false;
                        continue;
                    }
                    boolean did = store.dropPartition(table, month);
                    if (did) {
                        dropped++;
                        actions.add(action(table, month, "DROPPED"));
                    } else {
                        skippedMissing++;
                        actions.add(action(table, month, "SKIPPED_MISSING"));
                    }
                } catch (RuntimeException ex) {
                    allDropsOk = false;
                    failures.add(failure(table, month, "DROP", ex));
                    log.warn("obs purge drop failed table={} month={}", table.tableName(), month, ex);
                }
            }
            if (!allDropsOk) {
                actions.add(Map.of(
                        "table", "obs_trace_lookup",
                        "month", month.toString(),
                        "action", "LOOKUP_SKIPPED_AFTER_DROP_FAILURE"));
                continue;
            }
            try {
                int n = store.deleteLookupForMonth(month);
                lookupDeleted += n;
                Map<String, Object> a = new LinkedHashMap<>();
                a.put("table", "obs_trace_lookup");
                a.put("month", month.toString());
                a.put("action", "LOOKUP_DELETED");
                a.put("rows", n);
                actions.add(a);
            } catch (RuntimeException ex) {
                failures.add(failureLookup(month, ex));
                log.warn("obs purge lookup delete failed month={}", month, ex);
            }
        }

        // --- 小时表（N=180，不碰 Lookup）---
        ObsPartitionTable hourly = ObsPartitionTable.OBS_TRACE_HOURLY;
        try {
            Set<YearMonth> hourlyExisting =
                    ObsPartitionPlanner.parseExistingMonths(store.listPartitionNames(hourly));
            List<YearMonth> hourlyDroppable = ObsPartitionPlanner.droppableMonths(
                    now, zone, hourlyExisting, ObsPartitionTable.RetentionKind.HOURLY);
            for (YearMonth month : hourlyDroppable) {
                try {
                    if (!RetentionPolicy.mayDrop(
                            now, month, ObservationLimits.HOURLY_RETENTION_DAYS, zone)) {
                        continue;
                    }
                    boolean did = store.dropPartition(hourly, month);
                    if (did) {
                        dropped++;
                        actions.add(action(hourly, month, "DROPPED"));
                    } else {
                        skippedMissing++;
                        actions.add(action(hourly, month, "SKIPPED_MISSING"));
                    }
                } catch (RuntimeException ex) {
                    failures.add(failure(hourly, month, "DROP", ex));
                    log.warn("obs purge hourly drop failed month={}", month, ex);
                }
            }
        } catch (RuntimeException ex) {
            failures.add(failure(hourly, null, "LIST", ex));
            log.warn("obs purge hourly list failed", ex);
        }

        return new PurgeResult(rawDroppable, dropped, skippedMissing, lookupDeleted, actions, failures);
    }

    private static Map<String, Object> action(ObsPartitionTable table, YearMonth month, String action) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", table.tableName());
        m.put("month", month.toString());
        m.put("partition", ObsPartitionNames.partitionName(month));
        m.put("action", action);
        return m;
    }

    private static Map<String, Object> failure(
            ObsPartitionTable table, YearMonth month, String op, RuntimeException ex) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", table.tableName());
        if (month != null) {
            m.put("month", month.toString());
            m.put("partition", ObsPartitionNames.partitionName(month));
        }
        m.put("op", op);
        m.put("errorClass", ex.getClass().getSimpleName());
        m.put("errorMessage", trim(ex.getMessage(), 256));
        return m;
    }

    private static Map<String, Object> failureLookup(YearMonth month, RuntimeException ex) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("table", "obs_trace_lookup");
        m.put("month", month.toString());
        m.put("op", "DELETE_LOOKUP");
        m.put("errorClass", ex.getClass().getSimpleName());
        m.put("errorMessage", trim(ex.getMessage(), 256));
        return m;
    }

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    public record PurgeResult(
            List<YearMonth> rawMonthsConsidered,
            int partitionsDropped,
            int skippedMissing,
            int lookupRowsDeleted,
            List<Map<String, Object>> actions,
            List<Map<String, Object>> failures) {
        public boolean ok() {
            return failures == null || failures.isEmpty();
        }
    }
}
