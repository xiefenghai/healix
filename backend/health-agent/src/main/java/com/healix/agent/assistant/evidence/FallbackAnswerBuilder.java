package com.healix.agent.assistant.evidence;

import com.healix.core.assistant.dto.EvidenceFact;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * P2：基于授权 EvidenceSet 的确定性降级文案。禁止读整张 sheet；禁止二次 LLM。
 */
@Component
public class FallbackAnswerBuilder {

    public static final String VALIDATOR_UNAVAILABLE =
            "事实校验暂时不可用，请稍后再试。我不会在未校验时给出健康数字结论。";

    /**
     * Validator FAIL / EvidenceSet 不可用时的确定性出口（P1 §6.3 → P2 完整实现）。
     *
     * @param evidenceSet 可为 null（EVIDENCE_SET_UNAVAILABLE）
     */
    public String buildForFail(EvidenceSet evidenceSet, List<EvidenceFailureCode> failureCodes) {
        if (evidenceSet == null) {
            return "目前无法根据已授权的健康记录确认相关数字。请稍后再试，或先在「记录」中补充数据。";
        }
        List<String> lines = new ArrayList<>();
        int n = 0;
        for (AuthorizedFact af : evidenceSet.entries()) {
            if (af == null || af.fact() == null || !StringUtils.hasText(af.fact().value())) {
                continue;
            }
            if (++n > 6) {
                break;
            }
            EvidenceFact f = af.fact();
            if (n == 1) {
                lines.add("根据当前问题已授权的记录：");
            }
            StringBuilder row = new StringBuilder("· ");
            row.append(StringUtils.hasText(f.label()) ? f.label() : (StringUtils.hasText(af.metric()) ? af.metric() : "记录"));
            row.append("：").append(f.value());
            if (StringUtils.hasText(f.unit())) {
                row.append(f.unit());
            }
            lines.add(row.toString());
        }
        if (n == 0) {
            String missingHint = missingHint(evidenceSet);
            return "目前无法根据已授权的健康记录确认你提到的数字结论。"
                    + (missingHint.isEmpty() ? "" : missingHint)
                    + "请补充记录后再问，或换一种不含未授权数值的问法。";
        }
        lines.add("以上仅包含本轮已授权事实；未列出的数字我不能确认。");
        if (failureCodes != null && failureCodes.contains(EvidenceFailureCode.UNSUPPORTED_DETERMINATE_CLAIM)) {
            lines.add("当前授权数据尚不足以支持确定结论。");
        }
        return String.join("\n", lines);
    }

    /** ERROR 固定文案；不调用事实条目降级。 */
    public String buildForError() {
        return VALIDATOR_UNAVAILABLE;
    }

    /**
     * 门闩不足等 Runner 侧确定性回落：只读 EvidenceSet.entries，不再扫整张 sheet。
     * set 为空时给中性缺数据文案。
     */
    public String buildFromAuthorizedOnly(EvidenceSet evidenceSet) {
        return buildForFail(evidenceSet, List.of());
    }

    private static String missingHint(EvidenceSet set) {
        if (set.missingRequired() == null || set.missingRequired().isEmpty()) {
            return "";
        }
        List<String> keys = new ArrayList<>();
        for (MissingFact m : set.missingRequired()) {
            if (m != null && StringUtils.hasText(m.requiredFactKey()) && keys.size() < 3) {
                keys.add(m.requiredFactKey());
            }
        }
        if (keys.isEmpty()) {
            return "";
        }
        return "缺少：" + String.join("、", keys) + "。";
    }
}
