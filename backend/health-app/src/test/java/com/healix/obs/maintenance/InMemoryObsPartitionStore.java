package com.healix.obs.maintenance;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** JDBC Stub：内存分区与 Lookup。类别：Mock/Stub，非真实 MySQL。 */
public final class InMemoryObsPartitionStore implements ObsPartitionStore {

    private final Map<ObsPartitionTable, Set<String>> partitions = new EnumMap<>(ObsPartitionTable.class);
    private final List<LookupRow> lookups = new CopyOnWriteArrayList<>();
    private final List<String> ddlLog = new CopyOnWriteArrayList<>();
    private final AtomicInteger addCalls = new AtomicInteger();
    private final AtomicInteger dropCalls = new AtomicInteger();
    private final AtomicInteger lookupDeleteCalls = new AtomicInteger();
    private final AtomicBoolean failNextAdd = new AtomicBoolean(false);
    private final AtomicBoolean failNextDrop = new AtomicBoolean(false);
    private final AtomicBoolean failNextLookupDelete = new AtomicBoolean(false);
    private final AtomicBoolean failList = new AtomicBoolean(false);

    public InMemoryObsPartitionStore() {
        for (ObsPartitionTable t : ObsPartitionTable.values()) {
            partitions.put(t, ConcurrentHashMap.newKeySet());
        }
    }

    public void seed(ObsPartitionTable table, YearMonth... months) {
        for (YearMonth m : months) {
            partitions.get(table).add(ObsPartitionNames.partitionName(m));
        }
    }

    public void seedAllTables(YearMonth... months) {
        for (ObsPartitionTable t : ObsPartitionTable.values()) {
            seed(t, months);
        }
    }

    public void addLookup(String traceId, LocalDateTime startTime) {
        lookups.add(new LookupRow(traceId, startTime));
    }

    public List<LookupRow> lookups() {
        return List.copyOf(lookups);
    }

    public List<String> ddlLog() {
        return List.copyOf(ddlLog);
    }

    public void failNextAdd() {
        failNextAdd.set(true);
    }

    public void failNextDrop() {
        failNextDrop.set(true);
    }

    public void failNextLookupDelete() {
        failNextLookupDelete.set(true);
    }

    public void failList(boolean v) {
        failList.set(v);
    }

    public int addCalls() {
        return addCalls.get();
    }

    public int dropCalls() {
        return dropCalls.get();
    }

    public int lookupDeleteCalls() {
        return lookupDeleteCalls.get();
    }

    @Override
    public Set<String> listPartitionNames(ObsPartitionTable table) {
        if (failList.get()) {
            throw new RuntimeException("list failed");
        }
        ObsPartitionTable.requireKnown(table.tableName());
        return Set.copyOf(partitions.get(table));
    }

    @Override
    public boolean addPartition(ObsPartitionTable table, YearMonth month) {
        ObsPartitionTable.requireKnown(table.tableName());
        String name = ObsPartitionNames.partitionName(month);
        ObsPartitionNames.requireValidPartitionName(name);
        addCalls.incrementAndGet();
        if (failNextAdd.compareAndSet(true, false)) {
            throw new RuntimeException("add failed");
        }
        Set<String> set = partitions.get(table);
        if (!set.add(name)) {
            return false;
        }
        ddlLog.add("ADD " + table.tableName() + " " + name);
        return true;
    }

    @Override
    public boolean dropPartition(ObsPartitionTable table, YearMonth month) {
        ObsPartitionTable.requireKnown(table.tableName());
        String name = ObsPartitionNames.partitionName(month);
        ObsPartitionNames.requireValidPartitionName(name);
        dropCalls.incrementAndGet();
        if (failNextDrop.compareAndSet(true, false)) {
            throw new RuntimeException("drop failed");
        }
        Set<String> set = partitions.get(table);
        if (!set.remove(name)) {
            return false;
        }
        ddlLog.add("DROP " + table.tableName() + " " + name);
        return true;
    }

    @Override
    public int deleteLookupForMonth(YearMonth month) {
        lookupDeleteCalls.incrementAndGet();
        if (failNextLookupDelete.compareAndSet(true, false)) {
            throw new RuntimeException("lookup delete failed");
        }
        LocalDateTime start = month.atDay(1).atStartOfDay();
        LocalDateTime end = month.plusMonths(1).atDay(1).atStartOfDay();
        List<LookupRow> keep = new ArrayList<>();
        int deleted = 0;
        for (LookupRow row : lookups) {
            if (!row.startTime.isBefore(start) && row.startTime.isBefore(end)) {
                deleted++;
            } else {
                keep.add(row);
            }
        }
        lookups.clear();
        lookups.addAll(keep);
        return deleted;
    }

    public record LookupRow(String traceId, LocalDateTime startTime) {}
}
