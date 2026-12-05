package com.healix.obs.core;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

/**
 * 核心三表访问。所有方法必须在调用方开启的同一 Connection / 事务内执行。
 */
public interface ObsCoreStore {

    void insertLookup(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException;

    Optional<ObsLookupSnapshot> selectLookupForUpdate(Connection connection, String traceId)
            throws SQLException;

    /** @return true 表示新插入头行；false 不会返回——主键冲突抛 SQLException 1062 */
    void insertHeader(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException;

    void upsertHourly(Connection connection, ObsCoreWriteRequest request, ObsLookupSnapshot stored)
            throws SQLException;
}
