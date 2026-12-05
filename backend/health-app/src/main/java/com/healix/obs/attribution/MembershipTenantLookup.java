package com.healix.obs.attribution;

import java.util.List;

/**
 * Patient 有效入组租户读取。仅允许在异步写入线程调用。
 * 实现应只委托 {@code PatientOrgMembershipMapper#listActiveByPeople}，不改业务语义。
 */
@FunctionalInterface
public interface MembershipTenantLookup {

    /**
     * @return 有效 Membership 上的 tenantId 列表（顺序与 Mapper 一致；元素可为 null）
     * @throws RuntimeException 查询失败时由调用方捕获并降级为 UNAFFILIATED
     */
    List<String> listActiveTenantIdsByPeople(String peopleId);
}
