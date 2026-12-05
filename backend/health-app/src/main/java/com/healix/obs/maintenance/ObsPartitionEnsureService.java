package com.healix.obs.maintenance;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 补齐未来分区（含当前月起共 4 个月）。幂等；单表失败不影响其他表。 */
public final class ObsPartitionEnsureService {

    private static final Logger log = LoggerFactory.getLogger(ObsPartitionEnsureService.class);

    private final ObsPartitionStore store;
    private final Clock clock;

    public ObsPartitionEnsureService(ObsPartitionStore store, Clock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public EnsureResult ensureAll() {
        List<YearMonth> needed = ObsPartitionPlanner.monthsToEnsure(clock);
        int added = 0;
        int skipped = 0;
        List<Map<String, Object>> failures = new ArrayList<>();
        List<Map<String, Object>> actions = new ArrayList<>();

        for (ObsPartitionTable table : ObsPartitionTable.values()) {
            Set<YearMonth> existing;
            try {
                existing = ObsPartitionPlanner.parseExistingMonths(store.listPartitionNames(table));
            } catch (RuntimeException ex) {
                failures.add(failure(table, null, "LIST", ex));
                log.warn("obs ensure list failed table={}", table.tableName(), ex);
                continue;
            }
            List<YearMonth> missing = ObsPartitionPlanner.missingMonthsToAdd(clock, existing);
            for (YearMonth month : needed) {
                if (existing.contains(month)) {
                    skipped++;
                    continue;
                }
                try {
                    boolean did = store.addPartition(table, month);
                    if (did) {
                        added++;
                        actions.add(Map.of(
                                "table", table.tableName(),
                                "month", month.toString(),
                                "partition", ObsPartitionNames.partitionName(month),
                                "action", "ADDED"));
                    } else {
                        skipped++;
                        actions.add(Map.of(
                                "table", table.tableName(),
                                "month", month.toString(),
                                "partition", ObsPartitionNames.partitionName(month),
                                "action", "SKIPPED_EXISTS"));
                    }
                } catch (RuntimeException ex) {
                    failures.add(failure(table, month, "ADD", ex));
                    log.warn(
                            "obs ensure add failed table={} month={}",
                            table.tableName(),
                            month,
                            ex);
                }
            }
        }

        return new EnsureResult(needed, added, skipped, actions, failures);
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

    private static String trim(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    public record EnsureResult(
            List<YearMonth> neededMonths,
            int added,
            int skippedExisting,
            List<Map<String, Object>> actions,
            List<Map<String, Object>> failures) {
        public boolean ok() {
            return failures == null || failures.isEmpty();
        }
    }
}
