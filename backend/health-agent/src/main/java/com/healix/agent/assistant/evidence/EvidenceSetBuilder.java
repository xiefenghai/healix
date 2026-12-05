package com.healix.agent.assistant.evidence;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.agent.assistant.planning.HealthDataRequirementPlan;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * 按已签收 Mapping 将 plan + sheet 投影为 EvidenceSet。不把整张 sheet 当授权集。
 *
 * <p>P0 S4：由 PatientReActRunner 在 prefetch 后调用；queryFailures 可由调用方传入（预拉失败摘要）。
 */
public final class EvidenceSetBuilder {

    private EvidenceSetBuilder() {}

    public static EvidenceSet build(
            HealthDataRequirementPlan plan,
            AssistantFactSheet sheet,
            TurnIdentity identity,
            List<QueryFailure> queryFailures) {
        List<QueryFailure> failures = queryFailures == null ? List.of() : List.copyOf(queryFailures);
        List<String> requiredFacts =
                plan == null || plan.requiredFacts() == null ? List.of() : plan.requiredFacts();

        boolean gate = FactIdMappingRules.requiresHealthFactGate(requiredFacts);
        if (!gate) {
            return new EvidenceSet(
                    identity,
                    false,
                    EvidenceOverallStatus.AVAILABLE,
                    true,
                    List.of(),
                    List.of(),
                    List.of(),
                    failures);
        }

        for (QueryFailure qf : failures) {
            if (qf != null && qf.blocking()) {
                return new EvidenceSet(
                        identity,
                        true,
                        EvidenceOverallStatus.QUERY_FAILED,
                        false,
                        List.of(),
                        List.of(new MissingFact("_query", "BLOCKING_QUERY_FAILURE", true)),
                        List.of(),
                        failures);
            }
        }

        boolean inCare = identity != null
                && sheet != null
                && "CARE".equalsIgnoreCase(sheet.getServiceMode());
        // 可信 inCare 以 Turn 身份侧为准：Caller 应保证 sheet.serviceMode 与 Turn 一致；
        // Builder 额外接受显式 inCare 重载见 build(..., inCare)。

        return buildInternal(requiredFacts, sheet, identity, failures, inCare);
    }

    /** 显式传入 inCare（与 TurnContext.inCare 对齐，避免仅依赖 sheet.serviceMode）。 */
    public static EvidenceSet build(
            HealthDataRequirementPlan plan,
            AssistantFactSheet sheet,
            TurnIdentity identity,
            boolean inCare,
            List<QueryFailure> queryFailures) {
        List<QueryFailure> failures = queryFailures == null ? List.of() : List.copyOf(queryFailures);
        List<String> requiredFacts =
                plan == null || plan.requiredFacts() == null ? List.of() : plan.requiredFacts();

        boolean gate = FactIdMappingRules.requiresHealthFactGate(requiredFacts);
        if (!gate) {
            return new EvidenceSet(
                    identity,
                    false,
                    EvidenceOverallStatus.AVAILABLE,
                    true,
                    List.of(),
                    List.of(),
                    List.of(),
                    failures);
        }

        for (QueryFailure qf : failures) {
            if (qf != null && qf.blocking()) {
                return new EvidenceSet(
                        identity,
                        true,
                        EvidenceOverallStatus.QUERY_FAILED,
                        false,
                        List.of(),
                        List.of(new MissingFact("_query", "BLOCKING_QUERY_FAILURE", true)),
                        List.of(),
                        failures);
            }
        }

        return buildInternal(requiredFacts, sheet, identity, failures, inCare);
    }

    private static EvidenceSet buildInternal(
            List<String> requiredFacts,
            AssistantFactSheet sheet,
            TurnIdentity identity,
            List<QueryFailure> failures,
            boolean inCare) {
        Map<String, EvidenceFact> byId = indexFacts(sheet);
        List<AuthorizedFact> entries = new ArrayList<>();
        List<MissingFact> missingRequired = new ArrayList<>();
        List<MissingFact> missingOptional = new ArrayList<>();
        Set<String> seenAuth = new LinkedHashSet<>();

        boolean allRequiredOk = true;
        boolean anyRequiredNotFound = false;

        for (String rawRf : requiredFacts) {
            if (!StringUtils.hasText(rawRf)) {
                continue;
            }
            String rf = rawRf.trim();
            if (FactIdMappingRules.RF_CAPABILITIES.equals(rf)
                    || FactIdMappingRules.RF_SERVICE.equals(rf)) {
                continue;
            }

            if (FactIdMappingRules.isPendingMappingRequiredFact(rf)) {
                allRequiredOk = false;
                missingRequired.add(new MissingFact(rf, "PENDING_MAPPING", true));
                continue;
            }

            RequirementResolution res = resolveRequirement(rf, inCare, byId);
            if (res == null) {
                allRequiredOk = false;
                missingRequired.add(new MissingFact(rf, "UNMAPPED_OR_UNAUTHORIZED", true));
                continue;
            }

            if (!res.satisfied()) {
                allRequiredOk = false;
                if ("NOT_FOUND".equals(res.failReason()) || "STALE".equals(res.failReason())) {
                    anyRequiredNotFound = true;
                }
                missingRequired.add(new MissingFact(rf, res.failReason(), true));
            }

            for (Projected p : res.requiredProjections()) {
                addEntry(entries, seenAuth, p, true);
            }
            for (Projected p : res.optionalProjections()) {
                if (p.fact() == null) {
                    missingOptional.add(new MissingFact(rf + ":" + p.wantedFactId(), "OPTIONAL_MISSING", false));
                } else {
                    addEntry(entries, seenAuth, p, false);
                }
            }
            for (String optId : res.optionalWantedMissing()) {
                missingOptional.add(new MissingFact(rf + ":" + optId, "OPTIONAL_MISSING", false));
            }
        }

        boolean sufficient = allRequiredOk;
        EvidenceOverallStatus status;
        if (!allRequiredOk) {
            status = anyRequiredNotFound && missingRequired.stream().allMatch(m ->
                            "NOT_FOUND".equals(m.reason()) || "STALE".equals(m.reason()))
                    ? EvidenceOverallStatus.NOT_FOUND
                    : EvidenceOverallStatus.INSUFFICIENT;
            // PENDING / UNMAPPED → INSUFFICIENT
            if (missingRequired.stream().anyMatch(m ->
                    "PENDING_MAPPING".equals(m.reason()) || "UNMAPPED_OR_UNAUTHORIZED".equals(m.reason()))) {
                status = EvidenceOverallStatus.INSUFFICIENT;
            }
        } else if (!missingOptional.isEmpty()) {
            status = EvidenceOverallStatus.MIXED;
        } else {
            status = EvidenceOverallStatus.AVAILABLE;
        }

        return new EvidenceSet(
                identity,
                true,
                status,
                sufficient,
                entries,
                missingRequired,
                missingOptional,
                failures);
    }

    private static void addEntry(
            List<AuthorizedFact> entries, Set<String> seenAuth, Projected p, boolean required) {
        if (p == null || p.fact() == null || !StringUtils.hasText(p.fact().factId())) {
            return;
        }
        String id = p.fact().factId();
        if (!FactIdMappingRules.isAuthorizedFactId(id)) {
            return;
        }
        if (!seenAuth.add(id)) {
            return;
        }
        String semantic = FactIdMappingRules.semanticForAuthorizedFactId(id);
        FactDirection dir = FactIdMappingRules.directionFromValue(semantic, p.fact().value());
        entries.add(new AuthorizedFact(
                p.fact(),
                FactIdMappingRules.metricForAuthorizedFactId(id),
                semantic,
                FactIdMappingRules.periodForAuthorizedFactId(id),
                dir,
                p.reason(),
                required));
    }

    private static Map<String, EvidenceFact> indexFacts(AssistantFactSheet sheet) {
        Map<String, EvidenceFact> map = new LinkedHashMap<>();
        if (sheet == null || sheet.getSlices() == null) {
            return map;
        }
        for (AssistantFactSheet.Slice slice : sheet.getSlices()) {
            if (slice == null || slice.getFacts() == null) {
                continue;
            }
            // ERROR slice：其中事实不可用
            if (AssistantConstants.STATUS_ERROR.equals(slice.getStatus())) {
                continue;
            }
            for (EvidenceFact f : slice.getFacts()) {
                if (f != null && StringUtils.hasText(f.factId()) && StringUtils.hasText(f.value())) {
                    map.putIfAbsent(f.factId(), f);
                }
            }
        }
        return map;
    }

    private static RequirementResolution resolveRequirement(
            String rf, boolean inCare, Map<String, EvidenceFact> byId) {
        return switch (rf) {
            case FactIdMappingRules.RF_WEIGHT_TREND_DELTA -> weightTrendDelta(byId);
            case FactIdMappingRules.RF_WEIGHT_CURRENT -> weightCurrent(inCare, byId);
            case FactIdMappingRules.RF_GLUCOSE_TREND -> glucoseTrend(byId);
            case FactIdMappingRules.RF_GLUCOSE_CURRENT -> glucoseCurrent(byId);
            case FactIdMappingRules.RF_BP_CURRENT -> bpCurrent(byId);
            case FactIdMappingRules.RF_GOAL_PROGRESS -> goalBySuffix(byId, "progressPct", List.of("current", "target", "name"));
            case FactIdMappingRules.RF_GOAL_REMAINING -> goalBySuffix(byId, "remaining", List.of());
            case FactIdMappingRules.RF_GOAL_STATUS -> goalBySuffix(byId, "reached", List.of());
            case FactIdMappingRules.RF_PLAN_TODAY, FactIdMappingRules.RF_PLAN_EXECUTION -> planOverview(byId);
            default -> null;
        };
    }

    private static RequirementResolution weightTrendDelta(Map<String, EvidenceFact> byId) {
        EvidenceFact delta = byId.get(FactIdMappingRules.FID_WEIGHT_DELTA);
        List<Projected> req = new ArrayList<>();
        List<Projected> opt = new ArrayList<>();
        List<String> optMissing = new ArrayList<>();
        if (delta == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        req.add(new Projected(delta, FactIdMappingRules.FID_WEIGHT_DELTA, "WEIGHT_TREND_DELTA:R"));
        for (String oid :
                List.of(
                        FactIdMappingRules.FID_WEIGHT_LATEST,
                        FactIdMappingRules.FID_WEIGHT_POINTS,
                        FactIdMappingRules.FID_WEIGHT_STALE)) {
            EvidenceFact f = byId.get(oid);
            if (f != null) {
                opt.add(new Projected(f, oid, "WEIGHT_TREND_DELTA:O"));
            } else if (!FactIdMappingRules.FID_WEIGHT_STALE.equals(oid)) {
                optMissing.add(oid);
            }
        }
        return RequirementResolution.ok(req, opt, optMissing);
    }

    /**
     * Mapping §2.2.1 互斥分支：先选分支再验 R。
     *
     * <p>A：Care 且存在有效 goal.*.current → 仅该 current 为 R。
     * B：Free 或 Care 无有效 goal.current → trend.WEIGHT.latest 且非 stale。
     */
    private static RequirementResolution weightCurrent(boolean inCare, Map<String, EvidenceFact> byId) {
        EvidenceFact goalCurrent = findFirstGoalWithSuffix(byId, "current");
        boolean goalsSliceError = false; // indexFacts 已跳过 ERROR slice

        if (inCare && goalCurrent != null && !goalsSliceError) {
            List<Projected> req =
                    List.of(new Projected(goalCurrent, goalCurrent.factId(), "WEIGHT_CURRENT:branchA"));
            List<Projected> opt = new ArrayList<>();
            String keyPrefix = goalKeyPrefix(goalCurrent.factId());
            if (keyPrefix != null) {
                EvidenceFact at = byId.get(keyPrefix + "currentAt");
                if (at != null) {
                    opt.add(new Projected(at, at.factId(), "WEIGHT_CURRENT:branchA:O"));
                }
            }
            return RequirementResolution.ok(req, opt, List.of());
        }

        // Branch B — Free 禁止走 A（即使误有 goal.current）
        EvidenceFact latest = byId.get(FactIdMappingRules.FID_WEIGHT_LATEST);
        if (latest == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        if (byId.containsKey(FactIdMappingRules.FID_WEIGHT_STALE)) {
            return RequirementResolution.fail("STALE");
        }
        return RequirementResolution.ok(
                List.of(new Projected(latest, FactIdMappingRules.FID_WEIGHT_LATEST, "WEIGHT_CURRENT:branchB")),
                List.of(),
                List.of());
    }

    private static RequirementResolution glucoseTrend(Map<String, EvidenceFact> byId) {
        EvidenceFact delta = byId.get(FactIdMappingRules.FID_GLUCOSE_DELTA);
        if (delta == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        List<Projected> opt = new ArrayList<>();
        EvidenceFact latest = byId.get(FactIdMappingRules.FID_GLUCOSE_LATEST);
        List<String> missing = new ArrayList<>();
        if (latest != null) {
            opt.add(new Projected(latest, latest.factId(), "GLUCOSE_TREND:O"));
        } else {
            missing.add(FactIdMappingRules.FID_GLUCOSE_LATEST);
        }
        return RequirementResolution.ok(
                List.of(new Projected(delta, delta.factId(), "GLUCOSE_TREND:R")), opt, missing);
    }

    private static RequirementResolution glucoseCurrent(Map<String, EvidenceFact> byId) {
        EvidenceFact latest = byId.get(FactIdMappingRules.FID_GLUCOSE_LATEST);
        if (latest == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        return RequirementResolution.ok(
                List.of(new Projected(latest, latest.factId(), "GLUCOSE_CURRENT:R")), List.of(), List.of());
    }

    private static RequirementResolution bpCurrent(Map<String, EvidenceFact> byId) {
        EvidenceFact latest = byId.get(FactIdMappingRules.FID_BP_LATEST);
        if (latest == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        // 字面匹配：不得用 trend.BLOOD_PRESSURE.latest
        return RequirementResolution.ok(
                List.of(new Projected(latest, latest.factId(), "BP_CURRENT:R")), List.of(), List.of());
    }

    private static RequirementResolution goalBySuffix(
            Map<String, EvidenceFact> byId, String requiredSuffix, List<String> optionalSuffixes) {
        EvidenceFact primary = findFirstGoalWithSuffix(byId, requiredSuffix);
        if (primary == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        // missing 存在则该目标通常 INSUFFICIENT
        String prefix = goalKeyPrefix(primary.factId());
        if (prefix != null && byId.containsKey(prefix + "missing")) {
            return RequirementResolution.fail("GOAL_MISSING");
        }
        List<Projected> req = List.of(new Projected(primary, primary.factId(), "GOAL:" + requiredSuffix + ":R"));
        List<Projected> opt = new ArrayList<>();
        List<String> optMissing = new ArrayList<>();
        if (prefix != null) {
            for (String s : optionalSuffixes) {
                String id = prefix + s;
                if (!FactIdMappingRules.isAuthorizedFactId(id) && FactIdMappingRules.goalSuffix(id) == null) {
                    continue;
                }
                EvidenceFact f = byId.get(id);
                if (f != null && FactIdMappingRules.isAuthorizedFactId(f.factId())) {
                    opt.add(new Projected(f, f.factId(), "GOAL:" + s + ":O"));
                } else {
                    optMissing.add(id);
                }
            }
        }
        return RequirementResolution.ok(req, opt, optMissing);
    }

    private static RequirementResolution planOverview(Map<String, EvidenceFact> byId) {
        EvidenceFact done = byId.get(FactIdMappingRules.FID_PLAN_DONE);
        EvidenceFact total = byId.get(FactIdMappingRules.FID_PLAN_TOTAL);
        if (done == null || total == null) {
            return RequirementResolution.fail("NOT_FOUND");
        }
        try {
            if (Integer.parseInt(total.value().trim()) <= 0) {
                return RequirementResolution.fail("EMPTY_PLAN");
            }
        } catch (NumberFormatException e) {
            return RequirementResolution.fail("INVALID_TOTAL");
        }
        // plan.task.* 不授权完成态，不加入授权集
        return RequirementResolution.ok(
                List.of(
                        new Projected(done, done.factId(), "PLAN_OVERVIEW:R"),
                        new Projected(total, total.factId(), "PLAN_OVERVIEW:R")),
                List.of(),
                List.of());
    }

    private static EvidenceFact findFirstGoalWithSuffix(Map<String, EvidenceFact> byId, String suffix) {
        String end = "." + suffix;
        for (Map.Entry<String, EvidenceFact> e : byId.entrySet()) {
            String id = e.getKey();
            if (id != null && id.startsWith("goal.") && id.endsWith(end) && FactIdMappingRules.goalSuffix(id) != null) {
                return e.getValue();
            }
        }
        return null;
    }

    /** {@code goal.{key}.} 前缀。 */
    private static String goalKeyPrefix(String factId) {
        if (factId == null || !factId.startsWith("goal.")) {
            return null;
        }
        int last = factId.lastIndexOf('.');
        if (last <= 4) {
            return null;
        }
        return factId.substring(0, last + 1);
    }

    private record Projected(EvidenceFact fact, String wantedFactId, String reason) {}

    private record RequirementResolution(
            boolean satisfied,
            String failReason,
            List<Projected> requiredProjections,
            List<Projected> optionalProjections,
            List<String> optionalWantedMissing) {

        static RequirementResolution ok(
                List<Projected> req, List<Projected> opt, List<String> optMissing) {
            return new RequirementResolution(true, null, req, opt, optMissing);
        }

        static RequirementResolution fail(String reason) {
            return new RequirementResolution(false, reason, List.of(), List.of(), List.of());
        }
    }
}
