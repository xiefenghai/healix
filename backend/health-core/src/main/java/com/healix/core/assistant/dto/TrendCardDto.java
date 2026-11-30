package com.healix.core.assistant.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import lombok.Getter;
import lombok.Setter;

/**
 * 首页趋势摘要卡。点少于 2 时 sufficient=false、direction=UNKNOWN、delta=null。
 * 最近一条观测早于 14 天时 stale=true，文案只能称「较早的记录」。
 */
@Getter
@Setter
public class TrendCardDto {
    /** WEIGHT / BLOOD_PRESSURE / BLOOD_GLUCOSE / BMI / SLEEP / EXERCISE */
    private String metric;
    private String title;
    private String unit;
    /** OK / EMPTY / ERROR */
    private String status;
    private List<Point> points = new ArrayList<>();
    /** 最近一次的值（血压为收缩压）；无记录为 null */
    private BigDecimal latest;
    private LocalDateTime latestAt;
    /** 窗内首尾差（末 − 首）；点不足时为 null */
    private BigDecimal delta;
    /** UP / DOWN / FLAT / UNKNOWN */
    private String direction;
    private int pointCount;
    private boolean sufficient;
    private boolean stale;
    /** H / L / N；无参考范围或无数据为 null */
    private String refFlag;
    private String linkPath;

    // ---- 统计（窗内） ----
    private BigDecimal avg;
    private BigDecimal min;
    private BigDecimal max;
    /** 窗内合计（运动分钟） */
    private BigDecimal total;

    // ---- 血压 ----
    private BigDecimal systolic;
    private BigDecimal diastolic;
    private BigDecimal diastolicDelta;
    private String latestSourceId;

    // ---- 血糖 ----
    private String mealContext;

    // ---- BMI ----
    private BigDecimal heightCm;
    private BigDecimal weightKg;
    private LocalDateTime heightAt;
    private LocalDateTime weightAt;

    /** value2 仅血压使用（舒张压）。at 为观测时间，睡眠 / 运动取当天 0 点。 */
    public record Point(LocalDateTime at, BigDecimal value, BigDecimal value2, String sourceId) {}
}
