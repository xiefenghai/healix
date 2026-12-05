package com.healix.agent.assistant.evidence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.util.StringUtils;

/**
 * 确定性健康事实断言抽取（P1-b / W5 金标扩展）。无 LLM；宁可不抽（→ PASS）也不全文数字白名单。
 */
public final class HealthFactClaimExtractor {

    private static final Pattern WEIGHT_CURRENT = Pattern.compile(
            "(?:目前|当前|现在)?(?:的)?体重\\s*(?:大约|大概|约|左右)?\\s*(?:是|为|到)?\\s*(约|大约|大概)?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(kg|公斤|斤)?(?:左右)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WEIGHT_DELTA = Pattern.compile(
            "(?:近30天|近一个月|最近一个月|近一周|最近一周|近7天|最近)\\s*(?:体重)?\\s*(?:重了|轻了|上升了?|下降了?|增加了?|减少了?)\\s*([0-9]+(?:\\.[0-9]+)?)?\\s*(kg|公斤|斤)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WEIGHT_DIR_ONLY = Pattern.compile(
            "(?:最近|近一周|近30天)?(?:体重)\\s*(上升了?|下降了?|增加了?|减少了?|重了|轻了)(?!\\s*[0-9])",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GLUCOSE_CURRENT = Pattern.compile(
            "(?:血糖|空腹血糖)\\s*(?:大约|大概|约)?\\s*(?:是|为|到)?\\s*(约|大约|大概)?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(mmol/L|mmol|mg/dL)?(?:左右)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GLUCOSE_DELTA = Pattern.compile(
            "(?:近一周|最近一周|近7天|最近)\\s*(?:血糖)?\\s*(?:上升了?|下降了?|增加了?|减少了?)\\s*([0-9]+(?:\\.[0-9]+)?)?\\s*(mmol/L|mmol|mg/dL)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BP_CURRENT = Pattern.compile(
            "(?:血压)\\s*(?:大约|大概|约)?\\s*(?:是|为|到)?\\s*([0-9]{2,3})\\s*/\\s*([0-9]{2,3})",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BP_SYS_ONLY = Pattern.compile(
            "收缩压\\s*(?:大约|大概|约)?\\s*(?:是|为|到)?\\s*([0-9]{2,3}(?:\\.[0-9]+)?)\\s*(mmHg|毫米汞柱)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern BMI_CURRENT = Pattern.compile(
            "(?:BMI|体质指数)\\s*(?:大约|大概|约)?\\s*(?:是|为|到)?\\s*([0-9]+(?:\\.[0-9]+)?)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GOAL_PCT = Pattern.compile(
            "(?:完成了?|进度)\\s*(?:大约|大概|约)?\\s*([0-9]+(?:\\.[0-9]+)?)\\s*%",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern PLAN_RATIO = Pattern.compile(
            "(?:今天|今日)?(?:完成)\\s*([0-9]+)\\s*/\\s*([0-9]+)",
            Pattern.CASE_INSENSITIVE);

    private HealthFactClaimExtractor() {}

    public static List<HealthFactClaim> extract(String draftText) {
        if (!StringUtils.hasText(draftText)) {
            return List.of();
        }
        String text = draftText.trim();
        List<HealthFactClaim> out = new ArrayList<>();

        Matcher m = WEIGHT_CURRENT.matcher(text);
        while (m.find()) {
            boolean approx = isApprox(m.group()) || StringUtils.hasText(m.group(1));
            out.add(new HealthFactClaim(
                    "WEIGHT",
                    FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                    m.group(2),
                    normalizeUnit(m.group(3), "kg"),
                    FactDirection.N_A,
                    FactIdMappingRules.PERIOD_AS_OF,
                    m.group(),
                    true,
                    approx));
        }

        m = WEIGHT_DELTA.matcher(text);
        while (m.find()) {
            String span = m.group();
            FactDirection dir = directionFromSpan(span);
            String val = m.group(1);
            out.add(new HealthFactClaim(
                    "WEIGHT",
                    FactIdMappingRules.SEMANTIC_DELTA,
                    val == null ? "" : val,
                    normalizeUnit(m.group(2), "kg"),
                    dir,
                    periodFromSpan(span),
                    span,
                    true,
                    false));
        }

        m = WEIGHT_DIR_ONLY.matcher(text);
        while (m.find()) {
            String span = m.group();
            out.add(new HealthFactClaim(
                    "WEIGHT",
                    FactIdMappingRules.SEMANTIC_DELTA,
                    "",
                    "",
                    directionFromSpan(span),
                    periodFromSpan(span),
                    span,
                    true,
                    false));
        }

        m = GLUCOSE_CURRENT.matcher(text);
        while (m.find()) {
            boolean approx = isApprox(m.group()) || StringUtils.hasText(m.group(1));
            out.add(new HealthFactClaim(
                    "BLOOD_GLUCOSE",
                    FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                    m.group(2),
                    normalizeUnit(m.group(3), "mmol/L"),
                    FactDirection.N_A,
                    FactIdMappingRules.PERIOD_AS_OF,
                    m.group(),
                    true,
                    approx));
        }

        m = GLUCOSE_DELTA.matcher(text);
        while (m.find()) {
            String span = m.group();
            out.add(new HealthFactClaim(
                    "BLOOD_GLUCOSE",
                    FactIdMappingRules.SEMANTIC_DELTA,
                    m.group(1) == null ? "" : m.group(1),
                    normalizeUnit(m.group(2), "mmol/L"),
                    directionFromSpan(span),
                    FactIdMappingRules.PERIOD_LAST_7_DAYS,
                    span,
                    true,
                    false));
        }

        m = BP_CURRENT.matcher(text);
        while (m.find()) {
            out.add(new HealthFactClaim(
                    "BP",
                    FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                    m.group(1) + "/" + m.group(2),
                    "mmHg",
                    FactDirection.N_A,
                    FactIdMappingRules.PERIOD_AS_OF,
                    m.group(),
                    true,
                    isApprox(m.group())));
        }

        m = BP_SYS_ONLY.matcher(text);
        while (m.find()) {
            // 收缩压单侧：不得当作整体血压授权；metric 用 BP_SYS 以便与 bloodPressure 整对匹配失败→NUMBER/METRIC
            out.add(new HealthFactClaim(
                    "BP_SYS",
                    FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                    m.group(1),
                    "mmHg",
                    FactDirection.N_A,
                    FactIdMappingRules.PERIOD_AS_OF,
                    m.group(),
                    true,
                    false));
        }

        m = BMI_CURRENT.matcher(text);
        while (m.find()) {
            // BMI 当前值：Mapping 未授权 trend.BMI.latest 时应变 FAIL（防误放），不得升格授权
            out.add(new HealthFactClaim(
                    "BMI",
                    FactIdMappingRules.SEMANTIC_CURRENT_VALUE,
                    m.group(1),
                    "kg/m²",
                    FactDirection.N_A,
                    FactIdMappingRules.PERIOD_AS_OF,
                    m.group(),
                    true,
                    false));
        }

        m = GOAL_PCT.matcher(text);
        while (m.find()) {
            out.add(new HealthFactClaim(
                    "GOAL",
                    FactIdMappingRules.SEMANTIC_GOAL_PROGRESS,
                    m.group(1),
                    "%",
                    FactDirection.N_A,
                    "",
                    m.group(),
                    true,
                    isApprox(m.group())));
        }

        m = PLAN_RATIO.matcher(text);
        while (m.find()) {
            out.add(new HealthFactClaim(
                    "PLAN",
                    FactIdMappingRules.SEMANTIC_OTHER,
                    m.group(1) + "/" + m.group(2),
                    "",
                    FactDirection.N_A,
                    "",
                    m.group(),
                    true,
                    false));
        }

        return List.copyOf(out);
    }

    static boolean isApprox(String span) {
        if (span == null) {
            return false;
        }
        return span.contains("约") || span.contains("大概") || span.contains("大约") || span.contains("左右");
    }

    static String periodFromSpan(String span) {
        if (span != null && (span.contains("30天") || span.contains("一个月") || span.contains("1个月"))) {
            return FactIdMappingRules.PERIOD_LAST_30_DAYS;
        }
        if (span != null
                && (span.contains("一周") || span.contains("7天") || span.contains("最近"))) {
            return FactIdMappingRules.PERIOD_LAST_7_DAYS;
        }
        return FactIdMappingRules.PERIOD_LAST_7_DAYS;
    }

    private static String normalizeUnit(String raw, String defaultUnit) {
        if (!StringUtils.hasText(raw)) {
            return defaultUnit;
        }
        String u = raw.trim().toLowerCase(Locale.ROOT);
        return switch (u) {
            case "公斤", "kg" -> "kg";
            case "斤" -> "斤";
            case "mmol", "mmol/l" -> "mmol/L";
            case "mg/dl" -> "mg/dL";
            default -> raw.trim();
        };
    }

    private static FactDirection directionFromSpan(String span) {
        String s = span == null ? "" : span;
        if (s.contains("上升") || s.contains("增加") || s.contains("重了")) {
            return FactDirection.INCREASE;
        }
        if (s.contains("下降") || s.contains("减少") || s.contains("轻了")) {
            return FactDirection.DECREASE;
        }
        return FactDirection.N_A;
    }
}
