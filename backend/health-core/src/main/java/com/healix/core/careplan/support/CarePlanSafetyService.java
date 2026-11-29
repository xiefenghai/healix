package com.healix.core.careplan.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import com.healix.core.allergy.enums.AllergyStatusEnum;
import com.healix.core.allergy.service.AllergyQueryService.FoodAllergen;
import com.healix.core.careplan.dto.SafetyFlagDto;
import com.healix.core.careplan.support.CarePlanAllergenGuard.Hit;
import com.healix.core.careplan.enums.CarePlanSafetyLevelEnum;
import com.healix.core.field.FieldCatalog;
import com.healix.core.field.FieldDef;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

@Component
@RequiredArgsConstructor
public class CarePlanSafetyService {

    private final FieldCatalog fieldCatalog;

    public static final String ERR_ALLERGEN = "DIET_ALLERGEN_CONFLICT";
    public static final String ERR_INCOMPLETE = "PLAN_INCOMPLETE";
    public static final String ERR_HIGHLIGHT_BLOCK = "HIGHLIGHT_BLOCK";
    public static final String ERR_SAFETY_REDLINE = "SAFETY_REDLINE";
    public static final String WARN_CONTEXT = "CONTEXT_INCOMPLETE";
    public static final String WARN_NO_DISEASE = "NO_DISEASE_TAG";
    public static final String WARN_MISSING_RATIONALE = CarePlanRationaleSupport.WARN_MISSING;
    public static final String WARN_HYPO = "HYPOGLYCEMIA_RISK";
    public static final String WARN_INTOLERANCE = "DIET_INTOLERANCE";
    public static final String WARN_ALLERGY_UNKNOWN = "ALLERGY_UNKNOWN";
    /** 过敏史未采时，推荐/示例含虾蟹花生等常见高致敏物 */
    public static final String WARN_HIGH_ALLERGEN_FOOD = "HIGH_ALLERGEN_FOOD_UNCHECKED";
    public static final String WARN_HIGHLIGHT = "HIGHLIGHT_CAUTION";
    public static final String WARN_SAFETY_REDLINE = "SAFETY_REDLINE_CAUTION";
    /** LLM 未返回 healthGoals，已用模板 Resolver 兜底 */
    public static final String WARN_HEALTH_GOALS_FALLBACK = "HEALTH_GOALS_RESOLVER_FALLBACK";

    private static final java.util.regex.Pattern HIGH_ALLERGEN_FOOD =
            java.util.regex.Pattern.compile("虾|蟹|贝|海鲜|花生|腰果|杏仁|坚果|芒果|芝麻");

    /** 关节/医嘱限制场景禁止出现的高强度表述 */
    private static final java.util.regex.Pattern FORBIDDEN_HIGH_IMPACT =
            java.util.regex.Pattern.compile("跑步|跳绳|负重深蹲|负重训练|剧烈有氧|冲刺跑|HIIT|\\bRUN\\b|\\bVIGOROUS\\b");

    /** 仅首诊高亮相关 flag（打开方案页刷新提示文案用）。 */
    public List<SafetyFlagDto> highlightFlags(JsonNode contextSnapshot) {
        List<SafetyFlagDto> flags = new ArrayList<>();
        addHighlightFlags(flags, contextSnapshot);
        return flags;
    }

    public List<SafetyFlagDto> evaluate(
            JsonNode exercise,
            JsonNode diet,
            JsonNode execution,
            boolean contextIncomplete,
            boolean specialtyMismatch,
            boolean hypoglycemiaRisk) {
        return evaluate(
                exercise,
                diet,
                execution,
                contextIncomplete,
                specialtyMismatch,
                hypoglycemiaRisk,
                List.of(),
                null,
                null,
                false);
    }

    /**
     * @param foodAllergens 过敏史中的食物过敏/不耐受，用于全文命中推荐食物与示例食谱
     * @param allergyStatus 过敏史状态；UNKNOWN（未询问）时提示医护先采集
     * @param contextSnapshot 含 rationale.overview；可空
     * @param requireRationale 生成稿为 true；空白草稿为 false
     */
    public List<SafetyFlagDto> evaluate(
            JsonNode exercise,
            JsonNode diet,
            JsonNode execution,
            boolean contextIncomplete,
            boolean specialtyMismatch,
            boolean hypoglycemiaRisk,
            List<FoodAllergen> foodAllergens,
            AllergyStatusEnum allergyStatus) {
        return evaluate(
                exercise,
                diet,
                execution,
                contextIncomplete,
                specialtyMismatch,
                hypoglycemiaRisk,
                foodAllergens,
                allergyStatus,
                null,
                false);
    }

    public List<SafetyFlagDto> evaluate(
            JsonNode exercise,
            JsonNode diet,
            JsonNode execution,
            boolean contextIncomplete,
            boolean specialtyMismatch,
            boolean hypoglycemiaRisk,
            List<FoodAllergen> foodAllergens,
            AllergyStatusEnum allergyStatus,
            JsonNode contextSnapshot,
            boolean requireRationale) {
        List<SafetyFlagDto> flags = new ArrayList<>();
        if (!isExercisePresent(exercise) || !isDietPresent(diet) || !hasEnabledTask(execution)) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.ERROR.name(),
                    ERR_INCOMPLETE,
                    "方案三块需完整：运动、饮食，且执行计划至少 1 条启用任务"));
        }
        List<String> allergyHits = new ArrayList<>();
        List<String> intoleranceHits = new ArrayList<>();
        for (Hit hit : CarePlanAllergenGuard.conflicts(diet, foodAllergens)) {
            String desc = hit.where() + "「" + hit.text() + "」含" + hit.allergen().name();
            (hit.allergen().intolerance() ? intoleranceHits : allergyHits).add(desc);
        }
        SafetyFlagDto allergen = allergenConflict(diet);
        if (!allergyHits.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.ERROR.name(),
                    ERR_ALLERGEN,
                    "饮食与过敏史冲突：" + String.join("；", allergyHits)));
        } else if (allergen != null) {
            flags.add(allergen);
        }
        if (!intoleranceHits.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_INTOLERANCE,
                    "含患者不耐受食物，请确认食用量：" + String.join("；", intoleranceHits)));
        }
        if (allergyStatus == AllergyStatusEnum.UNKNOWN) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_ALLERGY_UNKNOWN,
                    "患者过敏史未采集，饮食建议无法排除过敏风险，建议先在档案中确认"));
            List<String> risky = highAllergenMentions(diet);
            if (!risky.isEmpty()) {
                flags.add(new SafetyFlagDto(
                        CarePlanSafetyLevelEnum.WARN.name(),
                        WARN_HIGH_ALLERGEN_FOOD,
                        "过敏史未采集，推荐/示例含常见高致敏食物（"
                                + String.join("、", risky)
                                + "），请先确认过敏史或改为禽肉/豆制品"));
            }
        }
        if (contextIncomplete) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_CONTEXT,
                    "患者档案或关键指标不完整，建议先完善后再制定/生成方案"));
        }
        if (specialtyMismatch) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_NO_DISEASE,
                    "已选专项管理但档案未见对应病种，请核对病种或改选方案类型"));
        }
        if (requireRationale
                && CarePlanRationaleSupport.missingBlockOrOverview(exercise, diet, execution, contextSnapshot)) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_MISSING_RATIONALE,
                    "生成理由不完整（缺总览或运动/饮食/执行块级理由），请审阅后确认"));
        }
        if (hypoglycemiaRisk) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_HYPO,
                    "存在低血糖相关风险信号，请审阅运动强度与注意事项"));
        }
        addHighlightFlags(flags, contextSnapshot);
        addSafetyRedlineFlags(flags, exercise, diet, execution, contextSnapshot);
        return flags;
    }

    /**
     * 进食障碍 / 关节问题 / 医嘱限运：服务端硬校验，不单靠 Prompt。
     * 违反最高优先级红线 → ERROR（不可发布）；次级冲突 → WARN（需确认）。
     */
    private void addSafetyRedlineFlags(
            List<SafetyFlagDto> flags,
            JsonNode exercise,
            JsonNode diet,
            JsonNode execution,
            JsonNode contextSnapshot) {
        if (contextSnapshot == null || contextSnapshot.isNull()) {
            return;
        }
        Set<String> codes = new LinkedHashSet<>();
        JsonNode redlines = contextSnapshot.get("safetyRedlines");
        if (redlines != null && redlines.isArray()) {
            for (JsonNode r : redlines) {
                String c = r.path("code").asText("").trim().toUpperCase(Locale.ROOT);
                if (StringUtils.hasText(c)) {
                    codes.add(c);
                }
            }
        }
        // 旧快照无 safetyRedlines 时，从档案摘要兜底
        JsonNode psych = contextSnapshot.path("basicArchive").path("psych");
        String ed = psych.path("eatingDisorderHistory").asText("").trim().toUpperCase(Locale.ROOT);
        if ("YES".equals(ed) || "UNSURE".equals(ed)) {
            codes.add("EATING_DISORDER");
        }
        JsonNode medical = contextSnapshot.path("basicArchive").path("medical");
        if (hasMeaningfulCodes(medical.path("jointIssues"))) {
            codes.add("JOINT_ISSUES");
        }
        if (hasMeaningfulCodes(medical.path("exerciseRestriction"))) {
            codes.add("EXERCISE_RESTRICTION");
        }
        if (codes.isEmpty()) {
            return;
        }

        String dietBlob = flattenText(diet);
        List<String> errors = new ArrayList<>();
        List<String> warns = new ArrayList<>();

        if (codes.contains("EATING_DISORDER")) {
            if (hasDailyWeighTask(execution)) {
                errors.add("进食障碍风险：执行计划仍含每日称重，须改为每周 1 次");
            }
            if (hasAggressiveDietLanguage(dietBlob)) {
                errors.add("进食障碍风险：饮食仍含激进减重/极端节食表述");
            }
            // 只扫周计划条目，勿把禁忌文案里的「禁止跑步」误判为执行动作
            if (weeklyPlanHasForbiddenHighImpact(exercise) || weeklyPlanHasVigorousIntensity(exercise)) {
                warns.add("进食障碍风险：运动强度偏高，请改为低冲击、非体重导向安排");
            }
        }
        if (codes.contains("JOINT_ISSUES") || codes.contains("EXERCISE_RESTRICTION")) {
            if (weeklyPlanHasForbiddenHighImpact(exercise)) {
                errors.add(
                        (codes.contains("EXERCISE_RESTRICTION") ? "存在运动医学限制" : "存在关节问题")
                                + "：方案仍含跑步/跳绳/负重或剧烈有氧，须改为低冲击");
            }
            if (weeklyPlanHasVigorousIntensity(exercise)) {
                errors.add("运动限制红线：强度仍为 VIGOROUS，须降为 LIGHT/MODERATE");
            }
        }
        if (codes.contains("EXERCISE_RESTRICTION")
                && !StringUtils.hasText(exercise.path("contraindications").toString().replaceAll("[\\[\\]\\s\"]", ""))) {
            warns.add("有医生限制运动，但 exercise.contraindications 为空，请补写禁忌");
        }

        if (!errors.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.ERROR.name(),
                    ERR_SAFETY_REDLINE,
                    "安全红线未落实，不能发布：\n" + String.join("\n", errors)));
        }
        if (!warns.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_SAFETY_REDLINE,
                    "安全红线需确认：\n" + String.join("\n", warns)));
        }
    }

    private static boolean hasMeaningfulCodes(JsonNode arr) {
        if (arr == null || !arr.isArray()) {
            return false;
        }
        for (JsonNode n : arr) {
            if (n == null || !n.isTextual()) {
                continue;
            }
            String c = n.asText("").trim();
            if (StringUtils.hasText(c) && !"NONE".equalsIgnoreCase(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasDailyWeighTask(JsonNode execution) {
        JsonNode tasks = execution == null ? null : execution.get("tasks");
        if (tasks == null || !tasks.isArray()) {
            return false;
        }
        for (JsonNode t : tasks) {
            if (t == null || !t.path("enabled").asBoolean(true)) {
                continue;
            }
            String code = t.path("code").asText("");
            String ref = t.path("relatedRef").asText("");
            String title = t.path("title").asText("");
            boolean weigh = "WEIGHT_LOG".equalsIgnoreCase(code)
                    || "WEIGHT".equalsIgnoreCase(ref)
                    || title.contains("称体重")
                    || title.contains("称重")
                    || (title.contains("体重") && (title.contains("记录") || title.contains("称")));
            if (!weigh) {
                continue;
            }
            String freq = t.path("frequency").asText("").trim().toUpperCase(Locale.ROOT);
            if ("QD".equals(freq) || "BID".equals(freq) || "TID".equals(freq) || title.contains("每日") || title.contains("每天")) {
                return true;
            }
        }
        return false;
    }

    private static String flattenText(JsonNode node) {
        return node == null || node.isNull() ? "" : node.toString();
    }

    private static boolean containsAny(String haystack, String... needles) {
        if (!StringUtils.hasText(haystack) || needles == null) {
            return false;
        }
        for (String n : needles) {
            if (StringUtils.hasText(n) && haystack.contains(n)) {
                return true;
            }
        }
        return false;
    }

    /** 进食障碍红线：正向激进减重话术才拦截；「避免/不做极端节食」等否定表述放行。 */
    private static final String[] ED_AGGRESSIVE_DIET_PHRASES = {
        "快速减重", "激进缺口", "极端节食", "每日热量缺口很大"
    };

    private static final String[] DIET_NEGATION_PREFIXES = {
        "避免", "不做", "禁止", "切勿", "不要", "勿", "不设", "杜绝", "拒绝", "非", "无", "别", "反对"
    };

    private static boolean hasAggressiveDietLanguage(String dietBlob) {
        if (!StringUtils.hasText(dietBlob)) {
            return false;
        }
        for (String phrase : ED_AGGRESSIVE_DIET_PHRASES) {
            if (containsUnnegated(dietBlob, phrase, DIET_NEGATION_PREFIXES)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 子串命中且紧前不是否定前缀才算违规。
     * 例：「避免极端节食」「不做极端节食话术」→ 放行；单独「极端节食」→ 拦截。
     */
    private static boolean containsUnnegated(String haystack, String needle, String[] negationPrefixes) {
        int from = 0;
        while (true) {
            int i = haystack.indexOf(needle, from);
            if (i < 0) {
                return false;
            }
            boolean negated = false;
            for (String prefix : negationPrefixes) {
                int start = i - prefix.length();
                if (start >= 0 && haystack.regionMatches(start, prefix, 0, prefix.length())) {
                    negated = true;
                    break;
                }
            }
            if (!negated) {
                return true;
            }
            from = i + needle.length();
        }
    }

    /**
     * 高冲击动作只检查 {@code weeklyPlan[].items[]} 的 {@code type}/{@code note}。
     * 不扫 goal / contraindications / precautions，避免「禁止跑步」被误杀。
     * {@code WALKING/步行 + LIGHT} 一律放行（即使备注提到禁止跑步）。
     */
    static boolean weeklyPlanHasForbiddenHighImpact(JsonNode exercise) {
        if (exercise == null || exercise.isNull()) {
            return false;
        }
        JsonNode weekly = exercise.get("weeklyPlan");
        if (weekly == null || !weekly.isArray()) {
            return false;
        }
        for (JsonNode day : weekly) {
            if (day == null || !day.isObject()) {
                continue;
            }
            JsonNode items = day.get("items");
            if (items == null || !items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                String type = item.path("type").asText("").trim();
                String intensity = item.path("intensity").asText("").trim();
                String note = item.path("note").asText("").trim();
                if (isSafeLightWalking(type, intensity)) {
                    continue;
                }
                String scan = (type + " " + note).trim();
                if (!StringUtils.hasText(scan)) {
                    continue;
                }
                if (FORBIDDEN_HIGH_IMPACT.matcher(scan).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    static boolean weeklyPlanHasVigorousIntensity(JsonNode exercise) {
        if (exercise == null || exercise.isNull()) {
            return false;
        }
        JsonNode weekly = exercise.get("weeklyPlan");
        if (weekly == null || !weekly.isArray()) {
            return false;
        }
        for (JsonNode day : weekly) {
            if (day == null || !day.isObject()) {
                continue;
            }
            JsonNode items = day.get("items");
            if (items == null || !items.isArray()) {
                continue;
            }
            for (JsonNode item : items) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                String intensity = item.path("intensity").asText("").trim();
                if ("VIGOROUS".equalsIgnoreCase(intensity) || intensity.contains("高强")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 低冲击步行：type=WALKING/WALK/步行/快走 且 intensity=LIGHT/低/轻 → 放行 */
    static boolean isSafeLightWalking(String type, String intensity) {
        if (!StringUtils.hasText(type) || !StringUtils.hasText(intensity)) {
            return false;
        }
        String t = type.trim().toUpperCase(Locale.ROOT);
        String i = intensity.trim().toUpperCase(Locale.ROOT);
        boolean walk =
                "WALKING".equals(t)
                        || "WALK".equals(t)
                        || type.contains("步行")
                        || type.contains("快走")
                        || type.contains("慢走");
        boolean light = "LIGHT".equals(i) || intensity.contains("低") || intensity.contains("轻");
        return walk && light;
    }

    /** 首诊高亮：BLOCK 不可发布；CAUTION/REFER 需确认。 */
    private void addHighlightFlags(List<SafetyFlagDto> flags, JsonNode contextSnapshot) {
        if (contextSnapshot == null || contextSnapshot.isNull()) {
            return;
        }
        JsonNode highlights = contextSnapshot.get("highlights");
        if (highlights == null || !highlights.isArray() || highlights.isEmpty()) {
            return;
        }
        // 历史快照可能缺 answerDisplay：从 intakeBrief.keyAnswers[].display 补
        if (highlights instanceof ArrayNode arr) {
            JsonNode keyAnswers = contextSnapshot.path("intakeBrief").path("keyAnswers");
            for (JsonNode h : arr) {
                if (!(h instanceof ObjectNode obj)) {
                    continue;
                }
                if (StringUtils.hasText(obj.path("answerDisplay").asText(""))) {
                    continue;
                }
                String field = obj.path("field").asText("");
                String display = keyAnswers.path(field).path("display").asText("").trim();
                if (StringUtils.hasText(display)) {
                    obj.put("answerDisplay", display);
                }
            }
        }
        List<String> blocks = new ArrayList<>();
        List<String> warns = new ArrayList<>();
        for (JsonNode h : highlights) {
            String sev = h.path("severity").asText("");
            String label = highlightLabel(h);
            String answer = h.path("answerDisplay").asText("").trim();
            String effect = h.path("planEffect").asText("").trim();
            if (!StringUtils.hasText(effect)) {
                effect = "请在方案中体现对应约束";
            }
            // 动作在前；来源带题干 + 答卷（便于发布确认一眼看懂触发原因）
            String source = label;
            if (StringUtils.hasText(answer)) {
                source = label + " → " + answer;
            }
            String msg = "【"
                    + ("REFER".equals(sev) ? "转介" : "BLOCK".equals(sev) ? "阻断" : "谨慎")
                    + "】"
                    + effect
                    + "（首诊题："
                    + source
                    + "）";
            if ("BLOCK".equals(sev)) {
                blocks.add(msg);
            } else if ("CAUTION".equals(sev) || "REFER".equals(sev)) {
                warns.add(msg);
            }
        }
        JsonNode goals = contextSnapshot.get("goals");
        if (goals != null
                && goals.path("lossBlocked").asBoolean(false)
                && "LOSS".equalsIgnoreCase(goals.path("mode").asText(""))) {
            blocks.add("高亮禁止减重，但目标模式仍为 LOSS");
        }
        if (!blocks.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.ERROR.name(),
                    ERR_HIGHLIGHT_BLOCK,
                    "存在阻断级高亮，不能按减重方案发布：\n" + String.join("\n", blocks)));
        }
        if (!warns.isEmpty()) {
            flags.add(new SafetyFlagDto(
                    CarePlanSafetyLevelEnum.WARN.name(),
                    WARN_HIGHLIGHT,
                    "首诊高亮需在方案中落实：\n" + String.join("\n", warns)));
        }
    }

    /** 优先高亮自带中文 label，否则查字段目录，最后才回退编码。 */
    private String highlightLabel(JsonNode h) {
        String label = h.path("label").asText("");
        if (StringUtils.hasText(label)) {
            return label.trim();
        }
        String field = h.path("field").asText("");
        if (!StringUtils.hasText(field)) {
            return "高亮";
        }
        return fieldCatalog
                .find(field)
                .map(FieldDef::label)
                .filter(StringUtils::hasText)
                .orElse(field);
    }

    public void assertPublishable(List<SafetyFlagDto> flags, List<String> ackWarnCodes) {
        Set<String> acked = new HashSet<>();
        if (ackWarnCodes != null) {
            ackWarnCodes.stream().filter(StringUtils::hasText).forEach(acked::add);
        }
        List<String> errors = new ArrayList<>();
        List<String> unackedWarns = new ArrayList<>();
        for (SafetyFlagDto flag : flags) {
            if (CarePlanSafetyLevelEnum.ERROR.name().equals(flag.level())) {
                errors.add(flag.code() + ": " + flag.message());
            } else if (CarePlanSafetyLevelEnum.WARN.name().equals(flag.level())
                    && !acked.contains(flag.code())) {
                unackedWarns.add(flag.code());
            }
        }
        if (!errors.isEmpty()) {
            throw new com.healix.common.exception.BusinessException(
                    "无法发布：" + String.join("；", errors));
        }
        if (!unackedWarns.isEmpty()) {
            throw new com.healix.common.exception.BusinessException(
                    "请确认警告后发布：" + String.join(", ", unackedWarns));
        }
    }

    /** 从推荐与示例餐中抽出常见高致敏物展示名（去重保序）。 */
    static List<String> highAllergenMentions(JsonNode diet) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (diet == null || diet.isNull()) {
            return List.of();
        }
        collectHighAllergenLabels(diet.get("recommended"), out);
        collectHighAllergenFromMeals(diet.get("sampleDay"), out);
        JsonNode week = diet.get("sampleWeek");
        if (week != null && week.isObject()) {
            week.fields().forEachRemaining(e -> collectHighAllergenFromMeals(e.getValue(), out));
        }
        return new ArrayList<>(out);
    }

    private static void collectHighAllergenLabels(JsonNode arr, Set<String> out) {
        if (arr == null || !arr.isArray()) {
            return;
        }
        for (JsonNode n : arr) {
            String label = n == null || n.isNull()
                    ? ""
                    : (n.isTextual() ? n.asText() : n.path("label").asText(n.path("code").asText("")));
            addHighAllergenLabels(label, out);
        }
    }

    private static void collectHighAllergenFromMeals(JsonNode sample, Set<String> out) {
        if (sample == null || !sample.isObject()) {
            return;
        }
        sample.fields().forEachRemaining(e -> {
            JsonNode v = e.getValue();
            if (v == null || v.isNull()) {
                return;
            }
            String text = v.isTextual() ? v.asText() : v.path("text").asText("");
            addHighAllergenLabels(text, out);
        });
    }

    private static void addHighAllergenLabels(String text, Set<String> out) {
        if (!StringUtils.hasText(text) || !HIGH_ALLERGEN_FOOD.matcher(text).find()) {
            return;
        }
        if (text.contains("虾") || text.contains("蟹") || text.contains("贝") || text.contains("海鲜")) {
            out.add("虾蟹/海鲜");
        }
        if (text.contains("花生")) {
            out.add("花生");
        }
        if (text.contains("坚果") || text.contains("腰果") || text.contains("杏仁")) {
            out.add("坚果");
        }
        if (text.contains("芒果")) {
            out.add("芒果");
        }
        if (text.contains("芝麻")) {
            out.add("芝麻");
        }
    }

    private SafetyFlagDto allergenConflict(JsonNode diet) {
        if (diet == null || diet.isNull()) {
            return null;
        }
        Set<String> avoid = codesOf(diet.get("allergensAvoid"));
        Set<String> recommended = codesOf(diet.get("recommended"));
        avoid.retainAll(recommended);
        if (avoid.isEmpty()) {
            return null;
        }
        return new SafetyFlagDto(
                CarePlanSafetyLevelEnum.ERROR.name(),
                ERR_ALLERGEN,
                "推荐食物与过敏原冲突：" + String.join(", ", avoid));
    }

    private Set<String> codesOf(JsonNode arr) {
        Set<String> out = new HashSet<>();
        if (arr == null || !arr.isArray()) {
            return out;
        }
        for (JsonNode n : arr) {
            if (n == null || n.isNull()) {
                continue;
            }
            if (n.isTextual()) {
                String c = normalizeCode(n.asText());
                if (StringUtils.hasText(c)) {
                    out.add(c);
                }
            } else if (n.hasNonNull("code")) {
                String c = normalizeCode(n.get("code").asText());
                if (StringUtils.hasText(c)) {
                    out.add(c);
                }
            }
        }
        return out;
    }

    public static String normalizeCode(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        return raw.trim().toUpperCase(Locale.ROOT).replaceAll("\\s+", "_");
    }

    private boolean isExercisePresent(JsonNode exercise) {
        return exercise != null
                && !exercise.isNull()
                && StringUtils.hasText(text(exercise, "goal"));
    }

    private boolean isDietPresent(JsonNode diet) {
        if (diet == null || diet.isNull()) {
            return false;
        }
        JsonNode principles = diet.get("principles");
        return principles != null && principles.isArray() && !principles.isEmpty();
    }

    private boolean hasEnabledTask(JsonNode execution) {
        if (execution == null || execution.isNull()) {
            return false;
        }
        JsonNode tasks = execution.get("tasks");
        if (tasks == null || !tasks.isArray()) {
            return false;
        }
        for (JsonNode t : tasks) {
            if (t != null && t.path("enabled").asBoolean(true) && StringUtils.hasText(text(t, "title"))) {
                return true;
            }
        }
        return false;
    }

    private String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() ? null : v.asText();
    }

    public String toFlagsJson(List<SafetyFlagDto> flags) {
        ArrayNode arr = JsonUtils.mapper().createArrayNode();
        for (SafetyFlagDto f : flags) {
            ObjectNode o = arr.addObject();
            o.put("level", f.level());
            o.put("code", f.code());
            o.put("message", f.message());
        }
        return JsonUtils.toJson(arr);
    }

    public List<SafetyFlagDto> parseFlags(String flagsJson) {
        List<SafetyFlagDto> out = new ArrayList<>();
        JsonNode arr = JsonUtils.readTree(flagsJson == null ? "[]" : flagsJson);
        if (arr == null || !arr.isArray()) {
            return out;
        }
        for (JsonNode n : arr) {
            out.add(new SafetyFlagDto(
                    n.path("level").asText(""),
                    n.path("code").asText(""),
                    n.path("message").asText("")));
        }
        return out;
    }

}
