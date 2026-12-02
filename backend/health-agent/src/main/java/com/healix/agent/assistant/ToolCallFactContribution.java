package com.healix.agent.assistant;

import com.healix.core.assistant.dto.EvidenceFact;
import java.util.List;

/**
 * B3：单次工具调用对 FactSheet 的成功事实贡献（调用级，非工具级切片关系）。
 *
 * <p>{@code factIds} 与 {@code contributedFacts} 必须满足 I1–I5 同长同序一致。
 */
public record ToolCallFactContribution(
        String callId,
        String toolCode,
        List<String> allowedSliceCodes,
        List<String> factIds,
        List<EvidenceFact> contributedFacts,
        boolean success) {

    public ToolCallFactContribution {
        allowedSliceCodes = allowedSliceCodes == null ? List.of() : List.copyOf(allowedSliceCodes);
        factIds = factIds == null ? List.of() : List.copyOf(factIds);
        contributedFacts = contributedFacts == null ? List.of() : List.copyOf(contributedFacts);
    }
}
