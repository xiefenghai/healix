package com.healix.obs.attribution;

import com.healix.core.patient.domain.PatientOrgMembership;
import com.healix.core.patient.mapper.PatientOrgMembershipMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 业务 Mapper 适配器：只读 {@link PatientOrgMembershipMapper#listActiveByPeople}，不改查询语义。
 */
public final class PatientOrgMembershipTenantLookup implements MembershipTenantLookup {

    private final PatientOrgMembershipMapper membershipMapper;

    public PatientOrgMembershipTenantLookup(PatientOrgMembershipMapper membershipMapper) {
        this.membershipMapper = Objects.requireNonNull(membershipMapper, "membershipMapper");
    }

    @Override
    public List<String> listActiveTenantIdsByPeople(String peopleId) {
        List<PatientOrgMembership> rows = membershipMapper.listActiveByPeople(peopleId);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<String> tenantIds = new ArrayList<>(rows.size());
        for (PatientOrgMembership row : rows) {
            tenantIds.add(row == null ? null : row.getTenantId());
        }
        return List.copyOf(tenantIds);
    }
}
