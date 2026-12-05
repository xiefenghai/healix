package com.healix.obs.maintenance;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

/** 分区维护存储。实现不得接受白名单外的表名。 */
public interface ObsPartitionStore {

    Set<String> listPartitionNames(ObsPartitionTable table);

    /** @return true 若执行了 ADD；false 若已存在而跳过 */
    boolean addPartition(ObsPartitionTable table, YearMonth month);

    /** @return true 若执行了 DROP；false 若分区不存在而跳过 */
    boolean dropPartition(ObsPartitionTable table, YearMonth month);

    /** 删除 Lookup 中落在 [monthStart, nextMonthStart) 的行。 */
    int deleteLookupForMonth(YearMonth month);

    record PartitionInfo(String name, LocalDateTime lessThan) {}

    default List<PartitionInfo> listPartitions(ObsPartitionTable table) {
        return listPartitionNames(table).stream()
                .filter(ObsPartitionNames::isValidPartitionName)
                .sorted()
                .map(name -> {
                    YearMonth m = ObsPartitionNames.parsePartitionName(name);
                    return new PartitionInfo(
                            name,
                            m.plusMonths(1).atDay(1).atStartOfDay());
                })
                .toList();
    }
}
