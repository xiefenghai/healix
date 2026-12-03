package com.healix.agent.assistant;

import com.healix.agent.assistant.model.AssistantFactSheet;
import com.healix.core.assistant.dto.EvidenceFact;
import com.healix.core.assistant.support.AssistantConstants;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import org.springframework.util.StringUtils;

/**
 * 工具成功返回后，从本轮 built FactSheet 采集调用级贡献（观测/审计用）。
 *
 * <p>不再服务回答语义接地或 soft prove。
 */
public final class ToolCallFactContributionFactory {

    private ToolCallFactContributionFactory() {}

    /** 按工具白名单允许的切片码。 */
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

    /** 从本次 built 采集白名单内 OK 事实；同 call 内重复 factId 返回 null。 */
    public static ToolCallFactContribution tryBuildContribution(
            String callId, String toolCode, List<String> allowedSliceCodes, AssistantFactSheet built) {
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
