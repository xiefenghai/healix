package com.healix.agent.assistant.evidence;

import com.healix.agent.assistant.planning.HealthTimeRange;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * P1-b：确定性健康事实校验。只认 EvidenceSet；无 LLM / 无 IO。
 *
 * <p>W2：可选只读 {@link HealthTimeRange}（问句理解），不改 EvidenceFact。
 * W3：仅对带约数标记的断言应用展示容差，精确断言仍严格相等。
 */
@Component
public class EvidenceValidator {

    /** 体重约数展示容差（kg）；不用于无「约」字的精确断言。 */
    static final BigDecimal WEIGHT_APPROX_TOLERANCE_KG = new BigDecimal("0.51");
    /** 血糖约数展示容差（mmol/L）。 */
    static final BigDecimal GLUCOSE_APPROX_TOLERANCE = new BigDecimal("0.15");
    /** 血压单侧约数容差（mmHg）。 */
    static final BigDecimal BP_APPROX_TOLERANCE = new BigDecimal("3");

    public EvidenceValidationResult validate(
            EvidenceSet evidenceSet, TurnIdentity currentIdentity, String draftText) {
        return validate(evidenceSet, currentIdentity, draftText, null);
    }

    /**
     * @param questionTimeRange 问句侧时间理解（可 null）；用于防止 CURRENT 问句被 DELTA 结论蒙混
     */
    public EvidenceValidationResult validate(
            EvidenceSet evidenceSet,
            TurnIdentity currentIdentity,
            String draftText,
            HealthTimeRange questionTimeRange) {
        try {
            if (evidenceSet == null) {
                return EvidenceValidationResult.fail(
                        EvidenceFailureCode.EVIDENCE_SET_UNAVAILABLE, "evidenceSet null");
            }
            if (currentIdentity == null || !evidenceSet.matchesTurn(currentIdentity)) {
                return EvidenceValidationResult.fail(
                        EvidenceFailureCode.IDENTITY_MISMATCH, "turn identity mismatch");
            }

            List<HealthFactClaim> claims = HealthFactClaimExtractor.extract(draftText);
            if (claims.isEmpty()) {
                return EvidenceValidationResult.pass();
            }

            if (!evidenceSet.sufficientForAnswer()) {
                for (HealthFactClaim c : claims) {
                    if (c.determinate()) {
                        return EvidenceValidationResult.fail(
                                EvidenceFailureCode.UNSUPPORTED_DETERMINATE_CLAIM,
                                "insufficient set with determinate claim: " + c.rawSpan());
                    }
                }
            }

            List<EvidenceFailureCode> codes = new ArrayList<>();
            List<String> details = new ArrayList<>();
            for (HealthFactClaim claim : claims) {
                EvidenceFailureCode qFail = checkQuestionTimeRange(claim, questionTimeRange);
                if (qFail != null) {
                    codes.add(qFail);
                    details.add(qFail.name() + ":questionTime:" + claim.rawSpan());
                    continue;
                }
                EvidenceFailureCode code = matchClaim(evidenceSet, claim);
                if (code != null) {
                    codes.add(code);
                    details.add(code.name() + ":" + claim.rawSpan());
                }
            }
            if (!codes.isEmpty()) {
                return EvidenceValidationResult.fail(codes, details);
            }
            return EvidenceValidationResult.pass();
        } catch (RuntimeException ex) {
            return EvidenceValidationResult.error(
                    ex.getClass().getSimpleName() + ":" + (ex.getMessage() == null ? "" : ex.getMessage()));
        }
    }

    /**
     * W2：问句时间与草稿断言语义冲突时 FAIL（不改 EvidenceFact）。
     * CURRENT 问句不得用 DELTA/近30天窗口结论直接过关。
     */
    static EvidenceFailureCode checkQuestionTimeRange(HealthFactClaim claim, HealthTimeRange q) {
        if (q == null || q == HealthTimeRange.UNSPECIFIED || claim == null) {
            return null;
        }
        if (q == HealthTimeRange.CURRENT
                && FactIdMappingRules.SEMANTIC_DELTA.equals(claim.factSemantic())) {
            return EvidenceFailureCode.PERIOD_MISMATCH;
        }
        if (q == HealthTimeRange.RECENT_7_DAYS
                && FactIdMappingRules.PERIOD_LAST_30_DAYS.equals(claim.periodHint())) {
            return EvidenceFailureCode.PERIOD_MISMATCH;
        }
        return null;
    }

    private static EvidenceFailureCode matchClaim(EvidenceSet set, HealthFactClaim claim) {
        List<AuthorizedFact> candidates = new ArrayList<>();
        for (AuthorizedFact af : set.entries()) {
            if (af == null) {
                continue;
            }
            if (StringUtils.hasText(claim.metric())
                    && StringUtils.hasText(af.metric())
                    && !claim.metric().equalsIgnoreCase(af.metric())
                    && !metricAliasMatch(claim.metric(), af.metric())) {
                continue;
            }
            if (StringUtils.hasText(claim.factSemantic())
                    && StringUtils.hasText(af.factSemantic())
                    && !claim.factSemantic().equals(af.factSemantic())) {
                if (!(FactIdMappingRules.SEMANTIC_OTHER.equals(claim.factSemantic())
                        && "PLAN".equalsIgnoreCase(claim.metric()))) {
                    continue;
                }
            }
            candidates.add(af);
        }
        if (candidates.isEmpty()) {
            if (StringUtils.hasText(claim.metric())) {
                return EvidenceFailureCode.METRIC_MISMATCH;
            }
            return EvidenceFailureCode.NUMBER_UNSUPPORTED;
        }

        EvidenceFailureCode lastNumeric = EvidenceFailureCode.NUMBER_UNSUPPORTED;
        for (AuthorizedFact af : candidates) {
            EvidenceFailureCode unitFail = checkUnit(claim, af);
            if (unitFail != null) {
                lastNumeric = unitFail;
                continue;
            }
            EvidenceFailureCode dirFail = checkDirection(claim, af);
            if (dirFail != null) {
                lastNumeric = dirFail;
                continue;
            }
            EvidenceFailureCode periodFail = checkPeriod(claim, af);
            if (periodFail != null) {
                lastNumeric = periodFail;
                continue;
            }
            if (valuesCompatible(claim, af)) {
                return null;
            }
            lastNumeric = EvidenceFailureCode.NUMBER_UNSUPPORTED;
        }
        return lastNumeric;
    }

    private static boolean metricAliasMatch(String claimMetric, String authMetric) {
        String c = claimMetric.toUpperCase(Locale.ROOT);
        String a = authMetric.toUpperCase(Locale.ROOT);
        if (c.equals(a)) {
            return true;
        }
        // 体重
        if ("WEIGHT".equals(c) && (a.contains("WEIGHT") || "weight".equalsIgnoreCase(authMetric))) {
            return true;
        }
        if ("BLOOD_GLUCOSE".equals(c)
                && (a.contains("GLUCOSE") || a.contains("bloodGlucose") || a.contains("BLOOD_GLUCOSE"))) {
            return true;
        }
        // 整体血压：不得用 BP_SYS 单侧冒充
        if ("BP".equals(c) && (a.contains("BLOODPRESSURE") || a.contains("BLOOD_PRESSURE") || "bloodPressure".equalsIgnoreCase(authMetric))) {
            return true;
        }
        if ("GOAL".equals(c) && a.contains("GOAL")) {
            return true;
        }
        if ("PLAN".equals(c) && a.contains("PLAN")) {
            return true;
        }
        if ("BMI".equals(c) && a.contains("BMI")) {
            return true;
        }
        return false;
    }

    private static EvidenceFailureCode checkUnit(HealthFactClaim claim, AuthorizedFact af) {
        if (!StringUtils.hasText(claim.unit()) || af.fact() == null || !StringUtils.hasText(af.fact().unit())) {
            return null;
        }
        // 斤↔kg 允许换算比对（在 valuesCompatible）；此处仅拦完全无关单位
        String cu = normalizeUnit(claim.unit());
        String au = normalizeUnit(af.fact().unit());
        if (isWeightUnit(cu) && isWeightUnit(au)) {
            return null;
        }
        if (!cu.equalsIgnoreCase(au) && !unitSynonym(cu, au)) {
            return EvidenceFailureCode.UNIT_MISMATCH;
        }
        return null;
    }

    private static boolean isWeightUnit(String u) {
        String n = normalizeUnit(u).toLowerCase(Locale.ROOT);
        return "kg".equals(n) || "斤".equals(n);
    }

    private static EvidenceFailureCode checkDirection(HealthFactClaim claim, AuthorizedFact af) {
        if (claim.direction() == null || claim.direction() == FactDirection.N_A) {
            return null;
        }
        if (!FactIdMappingRules.SEMANTIC_DELTA.equals(af.factSemantic())) {
            return EvidenceFailureCode.DIRECTION_MISMATCH;
        }
        if (af.direction() == null || af.direction() == FactDirection.N_A) {
            return EvidenceFailureCode.DIRECTION_MISMATCH;
        }
        if (claim.direction() != af.direction()) {
            return EvidenceFailureCode.DIRECTION_MISMATCH;
        }
        return null;
    }

    private static EvidenceFailureCode checkPeriod(HealthFactClaim claim, AuthorizedFact af) {
        if (!StringUtils.hasText(claim.periodHint()) || !StringUtils.hasText(af.period())) {
            return null;
        }
        if (claim.periodHint().equals(af.period())) {
            return null;
        }
        // 近30天草稿 vs 仅授权 last_7_days → 明确 PERIOD_MISMATCH（W2）
        if (FactIdMappingRules.PERIOD_LAST_30_DAYS.equals(claim.periodHint())
                && FactIdMappingRules.PERIOD_LAST_7_DAYS.equals(af.period())) {
            return EvidenceFailureCode.PERIOD_MISMATCH;
        }
        if (FactIdMappingRules.PERIOD_LAST_7_DAYS.equals(claim.periodHint())
                && FactIdMappingRules.PERIOD_LAST_7_DAYS.equals(af.period())) {
            return null;
        }
        if (!periodSynonym(claim.periodHint(), af.period())) {
            return EvidenceFailureCode.PERIOD_MISMATCH;
        }
        return null;
    }

    private static boolean valuesCompatible(HealthFactClaim claim, AuthorizedFact af) {
        if (!StringUtils.hasText(claim.value())) {
            return true;
        }
        if (af.fact() == null || !StringUtils.hasText(af.fact().value())) {
            return false;
        }
        // BP_SYS 不得匹配 sys/dia 整对授权（防止单侧冒充）
        if ("BP_SYS".equalsIgnoreCase(claim.metric())) {
            return false;
        }
        String av = af.fact().value().trim();
        String cv = claim.value().trim();
        if ("PLAN".equalsIgnoreCase(claim.metric()) && cv.contains("/")) {
            return planRatioSupported(av, cv) || av.contains(cv) || cv.equals(av);
        }
        if (cv.contains("/") && av.contains("/")) {
            if (cv.equals(av)) {
                return true;
            }
            if (claim.approximate()) {
                return bpApproxMatch(cv, av);
            }
            return false;
        }
        try {
            BigDecimal c = toComparableNumber(cv, claim.unit());
            BigDecimal a = toComparableNumber(av, af.fact().unit());
            // 单位斤→kg 归一
            c = toKgIfNeeded(c, claim.unit());
            a = toKgIfNeeded(a, af.fact().unit());
            if (c.compareTo(a) == 0) {
                return true;
            }
            if (claim.approximate()) {
                BigDecimal tol = approxTolerance(claim.metric());
                return c.subtract(a).abs().compareTo(tol) <= 0;
            }
            return false;
        } catch (NumberFormatException ex) {
            return cv.equalsIgnoreCase(av);
        }
    }

    private static boolean bpApproxMatch(String claim, String auth) {
        String[] c = claim.split("/");
        String[] a = auth.split("/");
        if (c.length != 2 || a.length != 2) {
            return false;
        }
        try {
            BigDecimal cs = new BigDecimal(c[0].trim());
            BigDecimal cd = new BigDecimal(c[1].trim());
            BigDecimal as = new BigDecimal(stripNumber(a[0]));
            BigDecimal ad = new BigDecimal(stripNumber(a[1]));
            return cs.subtract(as).abs().compareTo(BP_APPROX_TOLERANCE) <= 0
                    && cd.subtract(ad).abs().compareTo(BP_APPROX_TOLERANCE) <= 0;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static BigDecimal approxTolerance(String metric) {
        if (metric == null) {
            return BigDecimal.ZERO;
        }
        return switch (metric.toUpperCase(Locale.ROOT)) {
            case "WEIGHT" -> WEIGHT_APPROX_TOLERANCE_KG;
            case "BLOOD_GLUCOSE" -> GLUCOSE_APPROX_TOLERANCE;
            case "BP" -> BP_APPROX_TOLERANCE;
            case "GOAL" -> new BigDecimal("1");
            default -> BigDecimal.ZERO;
        };
    }

    private static BigDecimal toComparableNumber(String raw, String unit) {
        return new BigDecimal(stripNumber(raw.replace("%", "")));
    }

    private static BigDecimal toKgIfNeeded(BigDecimal n, String unit) {
        if (unit != null && "斤".equals(normalizeUnit(unit))) {
            return n.multiply(new BigDecimal("0.5")).setScale(3, RoundingMode.HALF_UP);
        }
        return n;
    }

    private static boolean planRatioSupported(String authValue, String claimRatio) {
        return authValue != null && claimRatio != null && authValue.contains(claimRatio.split("/")[0]);
    }

    private static String stripNumber(String raw) {
        StringBuilder sb = new StringBuilder();
        boolean dot = false;
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '0' && ch <= '9') {
                sb.append(ch);
            } else if (ch == '.' && !dot) {
                sb.append(ch);
                dot = true;
            } else if (ch == '-' && sb.length() == 0) {
                sb.append(ch);
            } else if (sb.length() > 0) {
                break;
            }
        }
        return sb.toString();
    }

    private static String normalizeUnit(String u) {
        String x = u.trim().toLowerCase(Locale.ROOT);
        return switch (x) {
            case "公斤", "kg" -> "kg";
            case "斤" -> "斤";
            case "mmol", "mmol/l" -> "mmol/L";
            case "mg/dl" -> "mg/dL";
            case "mmhg", "毫米汞柱" -> "mmHg";
            default -> u.trim();
        };
    }

    private static boolean unitSynonym(String a, String b) {
        return normalizeUnit(a).equalsIgnoreCase(normalizeUnit(b));
    }

    private static boolean periodSynonym(String a, String b) {
        return a != null && a.equals(b);
    }
}
