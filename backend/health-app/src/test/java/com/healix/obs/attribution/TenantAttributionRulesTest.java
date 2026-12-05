package com.healix.obs.attribution;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TenantAttributionRulesTest {

    @Test
    void careCopilotNonEmptyTenant() {
        assertEquals("tenant-x", TenantAttributionRules.resolveCareCopilot("tenant-x"));
    }

    @Test
    void careCopilotBlankOrNullIsUnaffiliated() {
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolveCareCopilot(null));
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolveCareCopilot(""));
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolveCareCopilot("  "));
    }

    @Test
    void patientSingleMembership() {
        assertEquals("t1", TenantAttributionRules.resolvePatient(List.of("t1")));
    }

    @Test
    void patientMultipleSameTenant() {
        assertEquals("t1", TenantAttributionRules.resolvePatient(List.of("t1", "t1", "t1")));
    }

    @Test
    void patientMultipleDifferentTenants() {
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(List.of("t1", "t2")));
    }

    @Test
    void patientNullTenantId() {
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(Arrays.asList("t1", null)));
        List<String> onlyNull = new ArrayList<>();
        onlyNull.add(null);
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(onlyNull));
    }

    @Test
    void patientBlankTenantId() {
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(List.of("")));
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(List.of("t1", "  ")));
    }

    @Test
    void patientEmptyOrNullList() {
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(List.of()));
        assertEquals(ObsTenantIds.UNAFFILIATED, TenantAttributionRules.resolvePatient(null));
    }
}
