package com.healix.obs.detail;

import java.time.LocalDateTime;

/**
 * 明细载荷。内核只传 {@code detailId}；写入前必须经 {@link ObsDetailRegistry} 登记。
 * Token 字段由调用方填好，本层不合成。
 */
public sealed interface ObsDetailPayload
        permits ObsSpanDetail, ObsModelDetail, ObsToolDetail, ObsEventDetail, ObsErrorDetail {

    String detailId();

    String traceId();

    /** 与头表 start_time 一致，用作分区键。 */
    LocalDateTime traceStartTime();

    ObsDetailKind kind();
}
