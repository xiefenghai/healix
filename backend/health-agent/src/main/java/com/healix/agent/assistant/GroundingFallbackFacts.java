package com.healix.agent.assistant;

import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.util.StringUtils;

/**
 * B3 确定性事实说明选择器：调用级贡献 → 有效性（B1/B2）→ 业务相关过滤 → 最多 6 条只罗列。
 *
 * <p>禁止回扫累计 FactSheet；禁止 LLM / Planner。
 */
public final class GroundingFallbackFacts {

    public static final int MAX_FACTS = 6;

    /** 测试探针：本线程启用后统计 {@link #build} 调用次数（生产默认关闭）。 */
    private static final ThreadLocal<AtomicInteger> BUILD_CALL_PROBE = new ThreadLocal<>();

    public enum Theme {
        WEIGHT,
        BMI,
        BLOOD_PRESSURE,
        BLOOD_GLUCOSE,
        HBA1C,
        WAIST,
        SLEEP,
        EXERCISE,
        GOALS_GENERIC,
        PLAN_GENERIC,
        SERVICE,
        UNKNOWN
    }

    private GroundingFallbackFacts() {}

    /**
     * @return 事实说明正文；无相关有效事实时返回 {@code null}
     */
    public static String build(
            List<ToolCallFactContribution> contributions, String userMessage, String topicHint) {
        AtomicInteger probe = BUILD_CALL_PROBE.get();
        if (probe != null) {
            probe.incrementAndGet();
        }
        List<EvidenceFact> finalFacts = collectFinalFacts(contributions, userMessage, topicHint);
        if (finalFacts.isEmpty()) {
            return null;
        }
        return format(finalFacts);
    }

    /**
     * AD-FACT-01 Round 2：能否对<strong>与 {@link #build} 相同的最终事实集合</strong>做 soft prove。
     *
     * <p>最终集合 = Theme 过滤 → factId 排序 → 最多 {@link #MAX_FACTS} 条（与 build 共用
     * {@link #collectFinalFacts}）。不改 B3 Theme / 排序 / 截断 / 罗列规则。
     *
     * <p><b>实际证明语义（soft prove，非 ⊆）：</b>
     * <ul>
     *   <li>{@code null} / {@link AnswerRequirement#UNKNOWN} → 永不证明。</li>
     *   <li>最终集合为空（含 Theme {@link Theme#UNKNOWN}）→ 假。</li>
     *   <li>最终集合中至少 1 条命中当前 Requirement 允许字段（{@link AssistantReplyGuard#isAllowedFactId}）。</li>
     *   <li>最终集合中若出现<strong>其他</strong> Requirement 的独占字段 → 假。</li>
     *   <li>非独占元数据（如 {@code category}/{@code name}/{@code trend.*.latest}）仍可能留在最终集合并被 build
     *       罗列——这是沿用 B3 Theme 全量罗列，本闸门不另造元数据过滤规则。</li>
     * </ul>
     */
    public static boolean canProveRequirementMatch(
            AnswerRequirement requirement,
            List<ToolCallFactContribution> contributions,
            String userMessage,
            String topicHint) {
        if (requirement == null || requirement == AnswerRequirement.UNKNOWN) {
            return false;
        }
        List<EvidenceFact> finalFacts = collectFinalFacts(contributions, userMessage, topicHint);
        if (finalFacts.isEmpty()) {
            return false;
        }
        boolean hasRequired = false;
        for (EvidenceFact f : finalFacts) {
            String id = f == null ? null : f.factId();
            if (AssistantReplyGuard.isAllowedFactId(requirement, id)) {
                hasRequired = true;
                continue;
            }
            if (isExclusiveClaimFactId(id)) {
                // 其他 Requirement 独占字段混入最终罗列 → 无法证明匹配
                return false;
            }
        }
        return hasRequired;
    }

    /**
     * B3 最终事实集合（canProve 与 build 唯一共用）：有效贡献 → Theme 过滤 → factId 排序 → ≤{@link #MAX_FACTS}。
     *
     * @return 不可变语义下的新列表；无候选时为空列表（非 null）
     */
    static List<EvidenceFact> collectFinalFacts(
            List<ToolCallFactContribution> contributions, String userMessage, String topicHint) {
        Theme theme = resolveTheme(userMessage, topicHint);
        if (theme == Theme.UNKNOWN) {
            return List.of();
        }
        List<EvidenceFact> relevant = filterByTheme(collectValidFacts(contributions), theme);
        if (relevant.isEmpty()) {
            return List.of();
        }
        List<EvidenceFact> sorted = new ArrayList<>(relevant);
        sorted.sort(Comparator.comparing(f -> f.factId() == null ? "" : f.factId(), String::compareTo));
        if (sorted.size() > MAX_FACTS) {
            sorted = new ArrayList<>(sorted.subList(0, MAX_FACTS));
        }
        return sorted;
    }

    /** 是否属于任一非 UNKNOWN Requirement 的独占字段（Round1 isAllowedFactId 并集）。 */
    static boolean isExclusiveClaimFactId(String factId) {
        if (!StringUtils.hasText(factId)) {
            return false;
        }
        for (AnswerRequirement r : AnswerRequirement.values()) {
            if (r != AnswerRequirement.UNKNOWN && AssistantReplyGuard.isAllowedFactId(r, factId)) {
                return true;
            }
        }
        return false;
    }

    /** 测试用：启用本线程 build 调用计数。 */
    public static void enableBuildCallProbeForTest() {
        BUILD_CALL_PROBE.set(new AtomicInteger(0));
    }

    /** 测试用：清除探针。 */
    public static void clearBuildCallProbeForTest() {
        BUILD_CALL_PROBE.remove();
    }

    /** @return 本线程 build 调用次数；未启用探针时返回 -1 */
    public static int buildCallCountForTest() {
        AtomicInteger n = BUILD_CALL_PROBE.get();
        return n == null ? -1 : n.get();
    }

    /**
     * 主题识别（确定性关键词；非 LLM）。
     *
     * <p><b>规则：</b>
     * <ul>
     *   <li>已建模指标主题：WEIGHT/BMI/血压/血糖/HBA1C/WAIST/睡眠/运动（见关键词）。</li>
     *   <li>未建模健康主题：有界词表（如心率/体温/步数…），不无限扩词。</li>
     *   <li>已建模命中数 &gt; 1 → UNKNOWN（如体重+血压）。</li>
     *   <li>已建模 ≥1 且同时命中未建模 → UNKNOWN（如体重+心率）；禁止只答已支持部分。</li>
     *   <li>仅 1 个已建模且无未建模 → 该 theme（「体重管理目标」因含体重 → WEIGHT，不拆成多主题）。</li>
     *   <li>无指标命中时：「目标/进度」或 topic=GOAL → GOALS_GENERIC（「健康目标整体怎么样」）。</li>
     * </ul>
     *
     * <p><b>边界：</b>未建模识别仅覆盖有界词表；词表外的自然语言健康主题无法保证检出，
     * 此时可能仍按单一已建模主题作答——不声称任意自然语言完整识别。
     */
    static Theme resolveTheme(String userMessage, String topicHint) {
        String msg = userMessage == null ? "" : userMessage.trim();
        List<Theme> modeled = new ArrayList<>();
        if (containsAny(msg, "体重", "减重", "增重")) {
            modeled.add(Theme.WEIGHT);
        }
        if (containsAny(msg, "BMI", "bmi", "体质指数")) {
            modeled.add(Theme.BMI);
        }
        if (containsAny(msg, "血压")) {
            modeled.add(Theme.BLOOD_PRESSURE);
        }
        if (containsAny(msg, "血糖")) {
            modeled.add(Theme.BLOOD_GLUCOSE);
        }
        if (containsAny(msg, "糖化血红蛋白", "糖化", "HBA1C", "HbA1c", "hba1c")) {
            modeled.add(Theme.HBA1C);
        }
        if (containsAny(msg, "腰围")) {
            modeled.add(Theme.WAIST);
        }
        if (containsAny(msg, "睡眠")) {
            modeled.add(Theme.SLEEP);
        }
        if (containsAny(msg, "运动", "锻炼")) {
            modeled.add(Theme.EXERCISE);
        }

        int unmodeled = countUnmodeledHealthThemes(msg);
        // 多已建模，或「已建模 + 未建模」→ 整题 UNKNOWN（走 P13）
        if (modeled.size() > 1 || (modeled.size() >= 1 && unmodeled >= 1)) {
            return Theme.UNKNOWN;
        }
        if (modeled.size() == 1) {
            return modeled.get(0);
        }
        // 仅未建模（一个或多个）→ 无 B3 事实模型可答 → UNKNOWN
        if (unmodeled >= 1) {
            return Theme.UNKNOWN;
        }

        String topic = topicHint == null ? "" : topicHint.trim().toUpperCase(Locale.ROOT);
        if (containsAny(msg, "在管", "入组") || "SERVICE".equals(topic)) {
            return Theme.SERVICE;
        }
        if (containsAny(msg, "今日任务", "打卡") || "PLAN".equals(topic)) {
            return Theme.PLAN_GENERIC;
        }
        if (containsAny(msg, "目标", "进度") || "GOAL".equals(topic)) {
            return Theme.GOALS_GENERIC;
        }
        if ("SLEEP".equals(topic)) {
            return Theme.SLEEP;
        }
        if ("EXERCISE".equals(topic)) {
            return Theme.EXERCISE;
        }
        if ("SERVICE".equals(topic)) {
            return Theme.SERVICE;
        }
        return Theme.UNKNOWN;
    }

    /**
     * 有界未建模健康主题词表。同组多词计为 1 个独立主题。
     * 边界外用语不保证识别。
     */
    static int countUnmodeledHealthThemes(String msg) {
        if (!StringUtils.hasText(msg)) {
            return 0;
        }
        int n = 0;
        // 每组：同一未建模主题的同义词
        if (containsAny(msg, "心率", "心跳", "脉搏")) {
            n++;
        }
        if (containsAny(msg, "体温", "发热", "烧到")) {
            n++;
        }
        if (containsAny(msg, "步数", "走路步")) {
            n++;
        }
        if (containsAny(msg, "血氧", "SpO2", "spo2")) {
            n++;
        }
        if (containsAny(msg, "胆固醇", "甘油三酯")) {
            n++;
        }
        if (containsAny(msg, "尿酸")) {
            n++;
        }
        if (containsAny(msg, "心率变异", "HRV", "hrv")) {
            n++;
        }
        return n;
    }

    static List<EvidenceFact> collectValidFacts(List<ToolCallFactContribution> contributions) {
        List<EvidenceFact> out = new ArrayList<>();
        if (contributions == null) {
            return out;
        }
        Set<String> seenCallFact = new HashSet<>();
        for (ToolCallFactContribution c : contributions) {
            if (c == null || !c.success()) {
                continue;
            }
            if (!invariantsHold(c)) {
                // 半份贡献整段丢弃（选择器按无该条）
                continue;
            }
            for (EvidenceFact f : c.contributedFacts()) {
                if (!isValidFact(f)) {
                    continue;
                }
                String dedupeKey = c.callId() + "\0" + f.factId();
                if (!seenCallFact.add(dedupeKey)) {
                    continue;
                }
                out.add(f);
            }
        }
        return out;
    }

    static boolean invariantsHold(ToolCallFactContribution c) {
        List<String> ids = c.factIds();
        List<EvidenceFact> facts = c.contributedFacts();
        if (ids.size() != facts.size()) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < ids.size(); i++) {
            EvidenceFact f = facts.get(i);
            if (f == null || !StringUtils.hasText(f.factId()) || !ids.get(i).equals(f.factId())) {
                return false;
            }
            if (!seen.add(f.factId())) {
                return false;
            }
        }
        return true;
    }

    /** §7.3.3b：复用 B1/B2 语义，不另造 plausible 规则。 */
    static boolean isValidFact(EvidenceFact f) {
        if (f == null || !StringUtils.hasText(f.factId()) || !StringUtils.hasText(f.value())) {
            return false;
        }
        String id = f.factId();
        return !id.endsWith(".missing") && !id.endsWith(".pending");
    }

    static List<EvidenceFact> filterByTheme(List<EvidenceFact> facts, Theme theme) {
        Map<String, String> goalCategoryByKey = indexGoalCategories(facts);
        List<EvidenceFact> out = new ArrayList<>();
        for (EvidenceFact f : facts) {
            if (matchesTheme(f, theme, goalCategoryByKey)) {
                out.add(f);
            }
        }
        return out;
    }

    private static Map<String, String> indexGoalCategories(List<EvidenceFact> facts) {
        Map<String, String> map = new HashMap<>();
        for (EvidenceFact f : facts) {
            String[] parts = parseGoalFactId(f.factId());
            if (parts != null && "category".equals(parts[1]) && StringUtils.hasText(f.value())) {
                map.put(parts[0], f.value().trim());
            }
        }
        return map;
    }

    static boolean matchesTheme(EvidenceFact f, Theme theme, Map<String, String> goalCategoryByKey) {
        String id = f.factId();
        return switch (theme) {
            case WEIGHT -> matchesTrendPrefix(id, "trend.WEIGHT.")
                    || goalCategoryEquals(id, goalCategoryByKey, "WEIGHT");
            case BMI -> matchesTrendPrefix(id, "trend.BMI.")
                    || goalCategoryEquals(id, goalCategoryByKey, "BMI");
            case BLOOD_PRESSURE -> id.startsWith("trend.bp.")
                    || matchesTrendPrefix(id, "trend.BLOOD_PRESSURE.")
                    || goalCategoryEquals(id, goalCategoryByKey, "BLOOD_PRESSURE");
            case BLOOD_GLUCOSE -> matchesTrendPrefix(id, "trend.BLOOD_GLUCOSE.")
                    || goalCategoryEquals(id, goalCategoryByKey, "BLOOD_GLUCOSE");
            case HBA1C -> goalCategoryEquals(id, goalCategoryByKey, "HBA1C");
            case WAIST -> goalCategoryEquals(id, goalCategoryByKey, "WAIST");
            case SLEEP -> matchesTrendPrefix(id, "trend.SLEEP.")
                    || goalCategoryEquals(id, goalCategoryByKey, "SLEEP_HABIT");
            case EXERCISE -> matchesTrendPrefix(id, "trend.EXERCISE.")
                    || goalCategoryEquals(id, goalCategoryByKey, "EXERCISE_HABIT");
            case GOALS_GENERIC -> id.startsWith("goal.");
            case PLAN_GENERIC -> "plan.done".equals(id)
                    || "plan.total".equals(id)
                    || id.startsWith("plan.task.");
            case SERVICE -> "service.inCare".equals(id);
            case UNKNOWN -> false;
        };
    }

    private static boolean matchesTrendPrefix(String factId, String prefix) {
        return factId != null && factId.startsWith(prefix);
    }

    private static boolean goalCategoryEquals(
            String factId, Map<String, String> goalCategoryByKey, String expectedCategory) {
        String[] parts = parseGoalFactId(factId);
        if (parts == null) {
            return false;
        }
        String cat = goalCategoryByKey.get(parts[0]);
        return cat != null && cat.equalsIgnoreCase(expectedCategory);
    }

    /**
     * §7.3.3a：{@code goal.{stableKey}.{field}}；field=末段，stableKey=中间全部。
     *
     * @return {@code [stableKey, field]} 或 null
     */
    static String[] parseGoalFactId(String factId) {
        if (!StringUtils.hasText(factId) || !factId.startsWith("goal.")) {
            return null;
        }
        String rest = factId.substring("goal.".length());
        int lastDot = rest.lastIndexOf('.');
        if (lastDot <= 0 || lastDot >= rest.length() - 1) {
            return null;
        }
        String key = rest.substring(0, lastDot);
        String field = rest.substring(lastDot + 1);
        if (!StringUtils.hasText(key) || !StringUtils.hasText(field)) {
            return null;
        }
        return new String[] {key, field};
    }

    private static String format(List<EvidenceFact> facts) {
        StringBuilder sb = new StringBuilder();
        sb.append("根据你的记录：\n");
        for (EvidenceFact f : facts) {
            sb.append("· ")
                    .append(StringUtils.hasText(f.label()) ? f.label() : "记录")
                    .append("：")
                    .append(f.value());
            if (StringUtils.hasText(f.unit())) {
                sb.append(f.unit());
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static boolean containsAny(String msg, String... keys) {
        if (!StringUtils.hasText(msg) || keys == null) {
            return false;
        }
        for (String k : keys) {
            if (k != null && msg.contains(k)) {
                return true;
            }
        }
        return false;
    }

    /** B3 技术切片白名单（按工具）。 */
    public static List<String> allowedSliceCodesForTool(String toolCode) {
        if (!StringUtils.hasText(toolCode)) {
            return List.of();
        }
        return switch (toolCode) {
            case "getVitalTrends" -> List.of("TREND");
            case "getPlanAndGoals" -> List.of("GOALS", "PLAN_TODAY");
            case "getServiceMode" -> List.of("SERVICE");
            default -> List.of();
        };
    }

    /** 从本次 built 采集白名单内 OK 事实；违反 I1–I5（如同 call 内重复 factId）返回 null 表示登记失败。 */
    public static ToolCallFactContribution tryBuildContribution(
            String callId, String toolCode, List<String> allowedSliceCodes, com.healix.agent.assistant.model.AssistantFactSheet built) {
        if (!StringUtils.hasText(callId) || !StringUtils.hasText(toolCode)) {
            return null;
        }
        List<String> allowed =
                allowedSliceCodes == null ? List.of() : List.copyOf(new LinkedHashSet<>(allowedSliceCodes));
        List<String> ids = new ArrayList<>();
        List<EvidenceFact> facts = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        if (built != null && built.getSlices() != null) {
            for (var slice : built.getSlices()) {
                if (slice == null
                        || !StringUtils.hasText(slice.getCode())
                        || !allowed.contains(slice.getCode())
                        || !AssistantConstants.STATUS_OK.equals(slice.getStatus())
                        || slice.getFacts() == null) {
                    continue;
                }
                for (EvidenceFact f : slice.getFacts()) {
                    if (f == null || !StringUtils.hasText(f.factId()) || !StringUtils.hasText(f.value())) {
                        continue;
                    }
                    if (!seen.add(f.factId())) {
                        return null;
                    }
                    ids.add(f.factId());
                    facts.add(f);
                }
            }
        }
        return new ToolCallFactContribution(callId, toolCode, allowed, ids, facts, true);
    }
}
