package com.healix.core.assistant.support;

import java.time.ZoneId;

/** 健康助手共用常量（编码、时区、阈值）。 */
public final class AssistantConstants {

    private AssistantConstants() {}

    /** 上海自然日：趋势窗、建议 biz_date、日限额都按它算 */
    public static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    /** 首次进入时展示的「将用你的指标与方案作答」说明版本；改文案就递增，用户会再确认一次 */
    public static final String POLICY_VERSION = "2026-11-29";

    /** 助手事实表结构版本，写入 c_ai_session.context_version 与审计 */
    public static final int CONTEXT_VERSION = 1;

    public static final int SESSION_ACTIVE_LIMIT = 50;
    public static final int MESSAGE_MAX_LEN = 2000;
    public static final int CLIENT_MSG_ID_MAX_LEN = 64;
    public static final int TREND_WINDOW_DAYS = 7;
    /** 最近一条观测早于该天数：标「较早的记录」，不称近期变化 */
    public static final int STALE_AFTER_DAYS = 14;
    /** STREAMING / PENDING 超过该分钟数视为中断，允许同 clientMsgId 重新跑 */
    public static final int STREAMING_STALE_MINUTES = 5;
    public static final int MAX_DAILY_ADVICES = 3;

    // ---- 洞察 / 建议规则编码 ----
    public static final String RULE_METRIC_VS_REF = "METRIC_VS_REF";
    public static final String RULE_METRIC_SPARSE = "METRIC_SPARSE";
    public static final String RULE_METRIC_DELTA = "METRIC_DELTA";
    public static final String RULE_PLAN_PENDING = "PLAN_PENDING";
    public static final String RULE_PLAN_PROGRESS = "PLAN_PROGRESS";
    public static final String RULE_SLEEP_LOG = "SLEEP_LOG";
    public static final String RULE_EXERCISE_LOG = "EXERCISE_LOG";

    // ---- 趋势卡 metric 编码 ----
    public static final String METRIC_WEIGHT = "WEIGHT";
    public static final String METRIC_BLOOD_PRESSURE = "BLOOD_PRESSURE";
    public static final String METRIC_BLOOD_GLUCOSE = "BLOOD_GLUCOSE";
    public static final String METRIC_BMI = "BMI";
    public static final String METRIC_SLEEP = "SLEEP";
    public static final String METRIC_EXERCISE = "EXERCISE";

    // ---- 趋势方向 / 参考范围标记 ----
    public static final String DIR_UP = "UP";
    public static final String DIR_DOWN = "DOWN";
    public static final String DIR_FLAT = "FLAT";
    public static final String DIR_UNKNOWN = "UNKNOWN";

    public static final String REF_HIGH = "H";
    public static final String REF_LOW = "L";
    public static final String REF_NORMAL = "N";

    // ---- 块 / 卡片状态 ----
    public static final String STATUS_OK = "OK";
    public static final String STATUS_EMPTY = "EMPTY";
    public static final String STATUS_ERROR = "ERROR";
    public static final String STATUS_SKIPPED = "SKIPPED";
    public static final String STATUS_STALE = "STALE";

    // ---- 审计 safety_action ----
    public static final String SAFETY_NONE = "NONE";
    public static final String SAFETY_INPUT_BLOCK = "INPUT_BLOCK";
    public static final String SAFETY_OUTPUT_REPLACE = "OUTPUT_REPLACE";
    /**
     * 历史审计值（ARR / 数字接地 / GroundingFallback 已废弃，生产路径不再写入）。
     * 保留常量便于解读旧 audit 行。
     */
    public static final String SAFETY_GROUNDING_FAIL = "GROUNDING_FAIL";
    /** @deprecated 历史审计值；数字接地降级已删除 */
    public static final String SAFETY_GROUNDING_FALLBACK = "GROUNDING_FALLBACK";
    /** @deprecated 历史审计值；P13 语义降级已删除 */
    public static final String SAFETY_GROUNDING_SAFE_REPLY = "GROUNDING_SAFE_REPLY";

    /** @deprecated 历史文案；P13 语义降级已删除，生产路径不再使用 */
    public static final String P13_SAFE_REPLY =
            "这个问题我暂时没法结合你的记录准确回答，可以换个问法，或到健康页查看具体数据。";
}
