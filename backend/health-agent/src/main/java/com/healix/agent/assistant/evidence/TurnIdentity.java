package com.healix.agent.assistant.evidence;

import java.util.Objects;
import org.springframework.util.StringUtils;

/**
 * 当前 Turn 身份（挂载比对 / 使用前再确认）。
 *
 * <p>fail-closed：accountId / peopleId / tenantId / executionId 任一方缺失均不得视为「同一 Turn」。
 * 禁止把双方皆空（null/blank 相等）当成充分的身份一致证明。
 */
public record TurnIdentity(String accountId, String peopleId, String tenantId, String executionId) {

    public TurnIdentity {
        accountId = accountId == null ? "" : accountId;
        peopleId = peopleId == null ? "" : peopleId;
        tenantId = tenantId == null ? "" : tenantId;
        executionId = executionId == null ? "" : executionId;
    }

    /** 核心隔离键齐全（不含 executionId）。 */
    public boolean hasCoreIdentity() {
        return StringUtils.hasText(accountId)
                && StringUtils.hasText(peopleId)
                && StringUtils.hasText(tenantId);
    }

    /** 含 Turn 标识的完整身份。 */
    public boolean isComplete() {
        return hasCoreIdentity() && StringUtils.hasText(executionId);
    }

    /**
     * 核心身份一致。任一方缺少 accountId/peopleId/tenantId → false（fail closed）。
     */
    public boolean matches(TurnIdentity other) {
        if (other == null) {
            return false;
        }
        if (!hasCoreIdentity() || !other.hasCoreIdentity()) {
            return false;
        }
        return Objects.equals(accountId, other.accountId)
                && Objects.equals(peopleId, other.peopleId)
                && Objects.equals(tenantId, other.tenantId);
    }

    /**
     * 同 Turn 严格比对：核心身份 + 双方均非空且相等的 executionId。
     * 任一方 executionId 为空 → false（不得把双方皆空当成同 Turn）。
     */
    public boolean matchesStrict(TurnIdentity other) {
        if (!matches(other)) {
            return false;
        }
        if (!StringUtils.hasText(executionId) || !StringUtils.hasText(other.executionId)) {
            return false;
        }
        return Objects.equals(executionId, other.executionId);
    }
}
