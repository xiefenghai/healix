package com.healix.agent.carechat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healix.common.util.JsonUtils;
import com.healix.core.cockpit.dto.CockpitFocusDto;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * 把方案生成用的档案快照和驾驶舱近况裁成聊天回复需要的部分。
 *
 * <p>安全相关内容（病种、过敏、用药、指标、红线、高危首诊要点）全部保留；
 * 首诊长摘要、阻力策略、热量估算、内部流程待办等去掉。
 */
final class ChatReplyContextTrimmer {

    private static final int TEXT_MAX = 120;
    private static final int LIFESTYLE_MAX = 400;
    private static final int LAB_ITEM_LIMIT = 10;
    private static final int TASK_LIMIT = 3;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 与患者当前状况有关的待办；分组、报告审阅等内部流程不带 */
    private static final Set<String> RELEVANT_TASKS =
            Set.of("METRIC_ALERT", "EXERCISE_ALERT", "MED_FEEDBACK", "ASSESSMENT_ESCALATION", "FOLLOW_UP");
    private static final Set<String> EMPTY_CODES = Set.of("NONE", "NO", "UNKNOWN", "NKA");
    private static final Set<String> EMPTY_LABELS = Set.of("无", "没有", "都没有", "不清楚", "不知道");
    /** 首诊时的自报读数 → 对应的现行指标；有现行指标时不再带旧读数 */
    private static final Map<String, String> STALE_CLINICAL = Map.of(
            "latestSystolic", "BLOOD_PRESSURE_SYS",
            "latestDiastolic", "BLOOD_PRESSURE_DIA",
            "latestFpg", "BLOOD_GLUCOSE",
            "latestPpg", "BLOOD_GLUCOSE");

    private ChatReplyContextTrimmer() {}

    /** @param archive 已裁剪的档案；其中已有的病种、过敏、评估不再重复 */
    static String focus(CockpitFocusDto f, ObjectNode archive) {
        if (f == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        if (StringUtils.hasText(f.getBloodPressure())) {
            parts.add("最近血压：" + f.getBloodPressure() + (f.isBloodPressureHigh() ? "（偏高）" : "")
                    + (f.getBloodPressureAt() == null ? "" : "，测于 " + f.getBloodPressureAt().format(TIME_FMT)));
        }
        if (f.getPlanRate7d() != null) {
            parts.add("近7日依从：" + Math.round(f.getPlanRate7d() * 100) + "%");
        }
        String missed = f.getMedMissStreakDays() >= 2 ? "连续 " + f.getMedMissStreakDays() + " 天未按时服药" : "";
        if (f.getMedRate7d() != null) {
            parts.add("近7日服药：" + Math.round(f.getMedRate7d() * 100) + "%"
                    + (missed.isEmpty() ? "" : "（" + missed + "）"));
        } else if (!missed.isEmpty()) {
            parts.add(missed);
        }
        if (f.getWaterTargetMl() != null && f.getWaterTargetMl() > 0) {
            parts.add("现行方案饮水目标：" + f.getWaterTargetMl() + " ml");
        }
        if (StringUtils.hasText(f.getLifestyleSummary())) {
            // 运动禁忌在摘要末尾，超长时只截前面的饮食运动记录
            parts.add(clipLifestyle(f.getLifestyleSummary().trim()));
        }
        if (!has(archive, "diseaseLabels") && f.getDiseaseLabels() != null && !f.getDiseaseLabels().isEmpty()) {
            parts.add("病种：" + String.join("、", f.getDiseaseLabels()));
        }
        if (!has(archive, "allergens") && !has(archive, "allergyStatus") && StringUtils.hasText(f.getAllergyText())) {
            parts.add("过敏史：" + f.getAllergyText());
        }
        if (!has(archive, "assessments") && f.getAssessmentTags() != null) {
            List<String> tags = f.getAssessmentTags().stream()
                    .filter(t -> t != null && StringUtils.hasText(t.getText()))
                    .map(CockpitFocusDto.AssessmentTag::getText)
                    .toList();
            if (!tags.isEmpty()) {
                parts.add("评估标签：" + String.join("、", tags));
            }
        }
        if (f.getOpenTasks() != null) {
            List<String> tasks = f.getOpenTasks().stream()
                    .filter(t -> t != null && t.getTaskType() != null && RELEVANT_TASKS.contains(t.getTaskType()))
                    .map(t -> (t.getTaskTypeLabel() == null ? "" : t.getTaskTypeLabel())
                            + (StringUtils.hasText(t.getSummary()) ? "（" + clip(t.getSummary(), 60) + "）" : ""))
                    .filter(StringUtils::hasText)
                    .distinct()
                    .limit(TASK_LIMIT)
                    .toList();
            if (!tasks.isEmpty()) {
                parts.add("待跟进：" + String.join("、", tasks));
            }
        }
        return String.join("；", parts);
    }

    private static String clipLifestyle(String text) {
        int at = text.indexOf("运动禁忌");
        if (at < 0) {
            return clip(text, LIFESTYLE_MAX);
        }
        return clip(text.substring(0, at), LIFESTYLE_MAX) + text.substring(at);
    }

    static ObjectNode archive(JsonNode snap, List<String> safetyGuidelines) {
        ObjectNode out = JsonUtils.emptyObject();
        JsonNode basic = snap.path("basicArchive");

        put(out, "diseaseLabels", snap.path("diseaseLabels"));
        if (snap.path("hypoglycemiaRisk").asBoolean(false)) {
            out.put("hypoglycemiaRisk", true);
        }
        if (meaningful(snap.path("allergens"))) {
            put(out, "allergens", snap.path("allergens"));
        } else {
            put(out, "allergyStatus", snap.path("allergyStatus"));
        }
        put(out, "medications", medications(snap.path("activeMedicationDetails")));
        put(out, "medicationTypes", value(basic, "medicationFlags"));
        put(out, "supplements", value(basic, "supplements"));
        put(out, "latestMetrics", metrics(snap.path("latestMetrics")));
        put(out, "recentLabs", labs(snap.path("recentLabs")));
        put(out, "assessments", assessments(snap.path("assessments")));
        put(out, "diabetesClinical", clinical(snap, "diabetesClinical"));
        put(out, "hypertensionClinical", clinical(snap, "hypertensionClinical"));
        put(out, "medical", compact(basic.path("medical")));
        put(out, "women", compact(basic.path("women")));

        Set<String> redlineSources = new LinkedHashSet<>();
        put(out, "safetyRedlines", redlines(snap, redlineSources));
        put(out, "safetyGuidelines", array(safetyGuidelines));
        put(out, "cautions", cautions(snap.path("highlights"), redlineSources));

        put(out, "goals", goals(snap.path("goals")));
        put(out, "lifestyle", lifestyle(snap, basic));
        return out;
    }

    private static ArrayNode medications(JsonNode list) {
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        for (JsonNode m : list) {
            String name = text(m, "name");
            if (name.isEmpty()) {
                continue;
            }
            List<String> extra = new ArrayList<>();
            for (String k : List.of("dose", "frequency", "timingNote")) {
                if (!text(m, k).isEmpty()) {
                    extra.add(text(m, k));
                }
            }
            out.add(extra.isEmpty() ? name : name + "（" + String.join("，", extra) + "）");
        }
        return out;
    }

    private static ArrayNode metrics(JsonNode list) {
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        for (JsonNode m : list) {
            String label = text(m, "metricLabel").isEmpty() ? text(m, "metricType") : text(m, "metricLabel");
            out.add((label + " " + text(m, "value") + " " + text(m, "unit")).trim());
        }
        return out;
    }

    /** 报告按时间倒序，同名检验项只留最新一次。 */
    private static ArrayNode labs(JsonNode reports) {
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode r : reports) {
            String at = text(r, "sampledAt");
            String day = at.length() >= 10 ? at.substring(0, 10) : "";
            for (JsonNode item : r.path("items")) {
                String s = item.asText("").trim();
                if (s.isEmpty() || seen.size() >= LAB_ITEM_LIMIT) {
                    continue;
                }
                int eq = s.indexOf('=');
                if (seen.add(eq > 0 ? s.substring(0, eq) : s)) {
                    out.add(day.isEmpty() ? s : s + "（" + day + "）");
                }
            }
        }
        return out;
    }

    private static ArrayNode assessments(JsonNode list) {
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        for (JsonNode a : list) {
            String s = (text(a, "disease") + " " + text(a, "result")).trim();
            if (!s.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    private static ArrayNode redlines(JsonNode snap, Set<String> sources) {
        Set<String> lines = new LinkedHashSet<>();
        for (JsonNode r : snap.path("safetyRedlines")) {
            String source = text(r, "source");
            if (!source.isEmpty()) {
                sources.add(source);
            }
            String answer = text(r, "answer");
            String head = switch (text(r, "code")) {
                case "EATING_DISORDER" -> "进食障碍风险";
                case "JOINT_ISSUES" -> "关节问题（" + answer + "）";
                case "EXERCISE_RESTRICTION" -> "运动限制（" + answer + "）";
                default -> answer.isEmpty() ? text(r, "code") : answer;
            };
            List<String> rules = new ArrayList<>();
            for (String k : List.of("mustApplyExercise", "mustApplyDiet")) {
                for (String rule : text(r, k).split("；")) {
                    String t = rule.trim();
                    // 去掉写给方案生成器的落字段要求
                    if (t.isEmpty() || t.startsWith("contraindications 必须写入")) {
                        continue;
                    }
                    rules.add(t.replace("contraindications 须含", "禁忌：").replace("rationale ", ""));
                }
            }
            lines.add(rules.isEmpty() ? head : head + "：" + String.join("；", rules));
        }
        for (JsonNode h : snap.path("highlights")) {
            String sev = text(h, "severity").toUpperCase(Locale.ROOT);
            if (("BLOCK".equals(sev) || "REFER".equals(sev)) && !sources.contains(text(h, "field"))) {
                String line = highlight(h, true);
                if (!line.isEmpty()) {
                    lines.add(line);
                }
            }
        }
        if (snap.path("goals").path("lossBlocked").asBoolean(false)) {
            lines.add("当前不宜减重，不提减重或热量缺口建议");
        }
        return array(lines);
    }

    /** 一般注意项，只补结构化字段没有覆盖的内容。 */
    private static ArrayNode cautions(JsonNode highlights, Set<String> redlineSources) {
        Set<String> lines = new LinkedHashSet<>();
        for (JsonNode h : highlights) {
            String sev = text(h, "severity").toUpperCase(Locale.ROOT);
            String field = text(h, "field");
            if (!"CAUTION".equals(sev) || redlineSources.contains(field) || covered(field)) {
                continue;
            }
            String line = highlight(h, false);
            if (!line.isEmpty()) {
                lines.add(line);
            }
        }
        return array(lines);
    }

    private static boolean covered(String field) {
        return field.startsWith("goal.")
                || field.startsWith("disease.diabetes.")
                || field.startsWith("disease.hypertension.")
                || field.startsWith("basic.medical.")
                || field.startsWith("basic.women.")
                || field.startsWith("basic.weightHistory.")
                || field.startsWith("basic.familyHistory")
                || Set.of("basic.presentIllness", "basic.medicationFlags", "basic.supplements",
                        "basic.diet.taste", "basic.diet.restriction", "basic.diet.restrictionOther",
                        "basic.diet.sugaryDrinks", "basic.diet.mealRegularity", "basic.exercise.frequency",
                        "basic.sleep.disorder", "basic.sleep.quality", "basic.psych.stressLevel").contains(field);
    }

    private static String highlight(JsonNode h, boolean withFollowUp) {
        String label = text(h, "label").replaceAll("[（(]可多选[）)]", "").trim();
        String answer = text(h, "answerDisplay");
        String effect = text(h, "planEffect");
        String follow = withFollowUp ? text(h, "followUp") : "";
        String head = answer.isEmpty() ? label : label.isEmpty() ? answer : label + " " + answer;
        List<String> tail = new ArrayList<>();
        if (!effect.isEmpty()) {
            tail.add(effect);
        }
        if (!follow.isEmpty()) {
            tail.add(follow);
        }
        return tail.isEmpty() ? head : head + " → " + String.join("；", tail);
    }

    private static ObjectNode goals(JsonNode g) {
        ObjectNode out = JsonUtils.emptyObject();
        put(out, "mode", value(g, "mode"));
        put(out, "appeal", value(g, "primaryAppeal"));
        putText(out, "appealText", text(g, "appealText"));
        ArrayNode targets = JsonUtils.mapper().createArrayNode();
        for (JsonNode item : g.path("items")) {
            String target = text(item, "target");
            String metric = text(item, "metricLabel").isEmpty() ? text(item, "metric") : text(item, "metricLabel");
            if (!target.isEmpty() && !metric.isEmpty()) {
                targets.add(metric + " " + target);
            }
        }
        put(out, "targets", targets);
        putText(out, "constraints", text(g.path("preferences"), "constraintsDisplay"));
        putText(out, "pace", text(g, "pace"));
        return out;
    }

    private static ObjectNode lifestyle(JsonNode snap, JsonNode basic) {
        ObjectNode out = JsonUtils.emptyObject();
        JsonNode diet = basic.path("diet");
        put(out, "dietType", value(diet, "type"));
        put(out, "taste", value(diet, "taste"));
        put(out, "dietRestriction", value(diet, "restriction"));
        put(out, "dietRestrictionOther", value(diet, "restrictionOther"));
        put(out, "sugaryDrinks", value(diet, "sugaryDrinks"));
        put(out, "mealRegularity", value(diet, "mealRegularity"));
        put(out, "exerciseFrequency", value(basic.path("exercise"), "frequency"));
        put(out, "sleepQuality", value(basic.path("sleep"), "quality"));
        put(out, "sleepDisorder", value(basic.path("sleep"), "disorder"));
        put(out, "stress", value(basic.path("psych"), "stressLevel"));
        put(out, "smoking", habit(basic.path("lifestyle").path("smoking")));
        put(out, "drinking", habit(basic.path("lifestyle").path("drinking")));
        JsonNode profile = snap.path("lifestyleProfile");
        if (!"DAY".equals(text(profile, "workSchedule"))) {
            putText(out, "workSchedule", text(profile, "workScheduleLabel"));
        }
        return out;
    }

    /** 烟酒状态用编码判断，避免个别标签文案串用。 */
    private static JsonNode habit(JsonNode h) {
        String status = text(h, "status").toUpperCase(Locale.ROOT);
        if (status.isEmpty() || "NEVER".equals(status) || EMPTY_CODES.contains(status)) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        parts.add(switch (status) {
            case "CURRENT" -> "目前有";
            case "QUIT", "FORMER", "PAST" -> "已戒";
            case "OCCASIONAL" -> "偶尔";
            default -> text(h, "statusLabel").isEmpty() ? status : text(h, "statusLabel");
        });
        for (String k : List.of("type", "frequency", "amountPerDay")) {
            JsonNode v = value(h, k);
            if (v != null) {
                parts.add(v.asText());
            }
        }
        return JsonUtils.mapper().getNodeFactory().textNode(String.join("，", parts));
    }

    private static ObjectNode clinical(JsonNode snap, String key) {
        ObjectNode out = compact(snap.path(key));
        for (JsonNode m : snap.path("latestMetrics")) {
            String type = text(m, "metricType");
            STALE_CLINICAL.forEach((field, metric) -> {
                if (metric.equals(type)) {
                    out.remove(field);
                }
            });
        }
        return out;
    }

    /** 对象内的编码换成中文标签，去掉空值和「没有/不清楚」。 */
    private static ObjectNode compact(JsonNode obj) {
        ObjectNode out = JsonUtils.emptyObject();
        if (!obj.isObject()) {
            return out;
        }
        Iterator<Map.Entry<String, JsonNode>> it = obj.fields();
        while (it.hasNext()) {
            String key = it.next().getKey();
            if (isLabelOf(obj, key)) {
                continue;
            }
            put(out, key, value(obj, key));
        }
        return out;
    }

    private static boolean isLabelOf(JsonNode obj, String key) {
        for (String suffix : List.of("Labels", "Label")) {
            if (key.endsWith(suffix) && obj.has(key.substring(0, key.length() - suffix.length()))) {
                return true;
            }
        }
        return false;
    }

    private static JsonNode value(JsonNode obj, String key) {
        JsonNode raw = obj.path(key);
        if (!meaningful(raw)) {
            return null;
        }
        if (raw.isObject()) {
            ObjectNode nested = compact(raw);
            return nested.isEmpty() ? null : nested;
        }
        JsonNode label = obj.has(key + "Labels") ? obj.path(key + "Labels") : obj.path(key + "Label");
        boolean labeled = meaningful(label);
        if (raw.isArray()) {
            Set<String> items = new LinkedHashSet<>();
            boolean aligned = labeled && label.isArray() && label.size() == raw.size();
            for (int i = 0; i < raw.size(); i++) {
                String code = raw.get(i).asText("").trim();
                if (isEmptyValue(code)) {
                    continue;
                }
                items.add(aligned ? label.get(i).asText() : code);
            }
            if (!items.isEmpty() && labeled && label.isArray() && !aligned) {
                items.clear();
                for (JsonNode l : label) {
                    if (!isEmptyValue(l.asText(""))) {
                        items.add(l.asText());
                    }
                }
            }
            return items.isEmpty() ? null : array(items);
        }
        if (raw.isTextual()) {
            String code = raw.asText().trim();
            String shown = labeled && label.isTextual() ? label.asText().trim() : code;
            if (isEmptyValue(code) || isEmptyValue(shown)) {
                return null;
            }
            return JsonUtils.mapper().getNodeFactory().textNode(clip(shown, TEXT_MAX));
        }
        return raw;
    }

    private static boolean isEmptyValue(String v) {
        String t = v.trim();
        return t.isEmpty() || EMPTY_CODES.contains(t.toUpperCase(Locale.ROOT)) || EMPTY_LABELS.contains(t);
    }

    private static ArrayNode array(Iterable<String> values) {
        ArrayNode out = JsonUtils.mapper().createArrayNode();
        values.forEach(out::add);
        return out;
    }

    private static void put(ObjectNode out, String key, JsonNode v) {
        if (meaningful(v)) {
            out.set(key, v);
        }
    }

    private static void putText(ObjectNode out, String key, String v) {
        if (!v.isEmpty()) {
            out.put(key, clip(v, TEXT_MAX));
        }
    }

    private static boolean has(ObjectNode node, String key) {
        return node != null && node.has(key);
    }

    private static boolean meaningful(JsonNode v) {
        if (v == null || v.isMissingNode() || v.isNull()) {
            return false;
        }
        if (v.isContainerNode()) {
            return !v.isEmpty();
        }
        return !v.isTextual() || StringUtils.hasText(v.asText());
    }

    private static String text(JsonNode n, String key) {
        JsonNode v = n.path(key);
        return v.isValueNode() && !v.isNull() ? v.asText().trim() : "";
    }

    private static String clip(String s, int max) {
        return s.length() > max ? s.substring(0, max) + "…" : s;
    }
}
