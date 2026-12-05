package com.healix.obs.stageio;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

public interface StageIoStore {

    void insert(ObsStageIoRow row) throws SQLException;

    List<ObsStageIoRow> listByTrace(LocalDateTime traceStartTime, String traceId) throws SQLException;

    ObsStageIoRow find(LocalDateTime traceStartTime, String traceId, String spanId) throws SQLException;
}
