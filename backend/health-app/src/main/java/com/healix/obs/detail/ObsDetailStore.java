package com.healix.obs.detail;

import java.sql.Connection;
import java.sql.SQLException;

/** 五张明细表访问。调用方管理事务边界。 */
public interface ObsDetailStore {

    void insertSpan(Connection connection, ObsSpanDetail detail) throws SQLException;

    /** 按 model_call_id 绝对值覆盖非 null；null 不擦除。 */
    void upsertModel(Connection connection, ObsModelDetail detail) throws SQLException;

    void insertTool(Connection connection, ObsToolDetail detail) throws SQLException;

    void insertEvent(Connection connection, ObsEventDetail detail) throws SQLException;

    void insertError(Connection connection, ObsErrorDetail detail) throws SQLException;
}
