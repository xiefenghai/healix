package com.healix.core.assistant.support;

import java.math.BigDecimal;
import org.springframework.util.StringUtils;

/**
 * 展示用参考范围（成人默认），与 frontend-user 的 metric-ranges.ts 的 REFS 保持同一组数字。
 *
 * <p>这是「高于 / 低于参考范围」的描述性判断，不是诊断阈值，也不是危急值表；
 * 所以最高只会触发 P1 提示，不会升到 P0。
 */
public final class MetricReferenceRanges {

    public static final BigDecimal SYS_LOW = bd(90);
    public static final BigDecimal SYS_HIGH = bd(139);
    public static final BigDecimal DIA_LOW = bd(60);
    public static final BigDecimal DIA_HIGH = bd(89);
    public static final BigDecimal HR_LOW = bd(60);
    public static final BigDecimal HR_HIGH = bd(100);
    public static final BigDecimal BMI_LOW = new BigDecimal("18.5");
    public static final BigDecimal BMI_HIGH = new BigDecimal("23.9");

    public static final String MEAL_FASTING = "FASTING";
    public static final String MEAL_POSTPRANDIAL = "POSTPRANDIAL";
    public static final String MEAL_RANDOM = "RANDOM";

    private MetricReferenceRanges() {}

    /** 血压：收缩压或舒张压任一高于上限 → H；否则任一低于下限 → L。dia 缺失时只看收缩压。 */
    public static String flagBloodPressure(BigDecimal sys, BigDecimal dia) {
        if (sys == null) {
            return null;
        }
        if (sys.compareTo(SYS_HIGH) > 0 || (dia != null && dia.compareTo(DIA_HIGH) > 0)) {
            return AssistantConstants.REF_HIGH;
        }
        if (sys.compareTo(SYS_LOW) < 0 || (dia != null && dia.compareTo(DIA_LOW) < 0)) {
            return AssistantConstants.REF_LOW;
        }
        return AssistantConstants.REF_NORMAL;
    }

    /** 血糖按餐次：空腹 3.9~6.1，餐后 ≤7.8，随机 ≤11.1。未知餐次不判断。 */
    public static String flagGlucose(BigDecimal value, String mealContext) {
        if (value == null) {
            return null;
        }
        String meal = normalizeMeal(mealContext);
        if (MEAL_POSTPRANDIAL.equals(meal)) {
            return value.compareTo(new BigDecimal("7.8")) > 0 ? AssistantConstants.REF_HIGH : AssistantConstants.REF_NORMAL;
        }
        if (MEAL_RANDOM.equals(meal)) {
            return value.compareTo(new BigDecimal("11.1")) > 0 ? AssistantConstants.REF_HIGH : AssistantConstants.REF_NORMAL;
        }
        if (MEAL_FASTING.equals(meal)) {
            if (value.compareTo(new BigDecimal("6.1")) > 0) {
                return AssistantConstants.REF_HIGH;
            }
            if (value.compareTo(new BigDecimal("3.9")) < 0) {
                return AssistantConstants.REF_LOW;
            }
            return AssistantConstants.REF_NORMAL;
        }
        return null;
    }

    public static String flagHeartRate(BigDecimal value) {
        return flagRange(value, HR_LOW, HR_HIGH);
    }

    public static String flagBmi(BigDecimal value) {
        return flagRange(value, BMI_LOW, BMI_HIGH);
    }

    /** 空餐次按空腹（与前端一致）；非三种已知值返回 null。 */
    public static String normalizeMeal(String mealContext) {
        if (!StringUtils.hasText(mealContext)) {
            return MEAL_FASTING;
        }
        String m = mealContext.trim().toUpperCase();
        return switch (m) {
            case MEAL_FASTING, MEAL_POSTPRANDIAL, MEAL_RANDOM -> m;
            default -> null;
        };
    }

    public static String mealLabel(String mealContext) {
        String m = normalizeMeal(mealContext);
        if (MEAL_POSTPRANDIAL.equals(m)) {
            return "餐后";
        }
        if (MEAL_RANDOM.equals(m)) {
            return "随机";
        }
        return "空腹";
    }

    public static String glucoseRefText(String mealContext) {
        String m = normalizeMeal(mealContext);
        if (MEAL_POSTPRANDIAL.equals(m)) {
            return "≤7.8";
        }
        if (MEAL_RANDOM.equals(m)) {
            return "≤11.1";
        }
        return "3.9~6.1";
    }

    public static String bloodPressureRefText() {
        return "收缩压 90~139、舒张压 60~89";
    }

    public static String heartRateRefText() {
        return "60~100";
    }

    private static String flagRange(BigDecimal value, BigDecimal low, BigDecimal high) {
        if (value == null) {
            return null;
        }
        if (value.compareTo(high) > 0) {
            return AssistantConstants.REF_HIGH;
        }
        if (value.compareTo(low) < 0) {
            return AssistantConstants.REF_LOW;
        }
        return AssistantConstants.REF_NORMAL;
    }

    private static BigDecimal bd(int v) {
        return BigDecimal.valueOf(v);
    }
}
