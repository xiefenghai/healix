package com.healix.obs.attribution;

import java.util.List;

/**
 * 租户归属纯函数。不读 JWT、people.tenant_id、resolveHomeTenantId。
 */
public final class TenantAttributionRules {

    public static final String AGENT_CARE_COPILOT = "CARE_COPILOT";
    public static final String AGENT_PATIENT = "PATIENT";

    private TenantAttributionRules() {
    }

    /**
     * Care Copilot：只用会话 tenantId；空则 {@link ObsTenantIds#UNAFFILIATED}。
     */
    public static String resolveCareCopilot(String sessionTenantId) {
        if (sessionTenantId == null || sessionTenantId.isBlank()) {
            return ObsTenantIds.UNAFFILIATED;
        }
        return sessionTenantId;
    }

    /**
     * Patient：全部有效入组 tenantId 非空且完全相同才归属该租户；否则 UNAFFILIATED。
     *
     * @param activeMembershipTenantIds 已由 {@code listActiveByPeople} 得到的有效行上的 tenantId 列表
     *                                  （可含 null）；不得掺入档案或 JWT 租户
     */
    public static String resolvePatient(List<String> activeMembershipTenantIds) {
        if (activeMembershipTenantIds == null || activeMembershipTenantIds.isEmpty()) {
            return ObsTenantIds.UNAFFILIATED;
        }
        String confirmed = null;
        for (String tenantId : activeMembershipTenantIds) {
            if (tenantId == null || tenantId.isBlank()) {
                return ObsTenantIds.UNAFFILIATED;
            }
            if (confirmed == null) {
                confirmed = tenantId;
            } else if (!confirmed.equals(tenantId)) {
                return ObsTenantIds.UNAFFILIATED;
            }
        }
        return confirmed;
    }
}
