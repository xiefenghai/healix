package com.healix.obs.attribution;

/**
 * 观测租户保留编码。与 v0.2.1 §3 一致；开通租户时禁止占用。
 */
public final class ObsTenantIds {

    /** 无法确认归属时写入 Header / Hourly 的统一哨兵值。 */
    public static final String UNAFFILIATED = "TENANT_UNAFFILIATED";

    private ObsTenantIds() {
    }
}
