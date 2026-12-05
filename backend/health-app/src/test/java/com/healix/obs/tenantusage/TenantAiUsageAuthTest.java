package com.healix.obs.tenantusage;

import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.exception.BusinessException;
import com.healix.core.identity.enums.StaffRoleEnum;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.attribution.ObsTenantIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 租户隔离与角色：单元（RequestContext stub）。 */
class TenantAiUsageAuthTest {

    private final TenantAiUsageService service = new TenantAiUsageService(ObservationWriteSupport.disabled());

    @AfterEach
    void clear() {
        RequestContextHolder.clear();
    }

    @Test
    void tenantAdminAllowedWhenObsDisabled() {
        bind("tenant-A", StaffRoleEnum.TENANT_ADMIN.name());
        var resp = service.summary(LocalDateTime.now().minusHours(2), LocalDateTime.now());
        assertTrue(resp.empty());
        assertTrue(resp.tenantScopedNote().contains("当前登录租户"));
    }

    @Test
    void forgedTenantParamCannotOverrideContext() {
        bind("tenant-A", StaffRoleEnum.TENANT_ADMIN.name());
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.summaryForTenant("tenant-B", LocalDateTime.now().minusHours(1), LocalDateTime.now()));
        assertEquals(403, ex.getCode());
    }

    @Test
    void missingTenantRejected() {
        RequestContext ctx = new RequestContext();
        ctx.setAccountId("staff-1");
        ctx.setRoles(Set.of(StaffRoleEnum.TENANT_ADMIN.name()));
        RequestContextHolder.set(ctx);
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.summary(LocalDateTime.now().minusHours(1), LocalDateTime.now()));
        assertEquals(401, ex.getCode());
    }

    @Test
    void unaffiliatedTenantRejected() {
        bind(ObsTenantIds.UNAFFILIATED, StaffRoleEnum.TENANT_ADMIN.name());
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.summary(LocalDateTime.now().minusHours(1), LocalDateTime.now()));
        assertEquals(403, ex.getCode());
    }

    @Test
    void nonTenantAdminRejected() {
        bind("tenant-A", "ORG_ADMIN");
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> service.summary(LocalDateTime.now().minusHours(1), LocalDateTime.now()));
        assertEquals(403, ex.getCode());
    }

    @Test
    void rangeTooWideRejected() {
        bind("tenant-A", StaffRoleEnum.TENANT_ADMIN.name());
        LocalDateTime from = LocalDateTime.of(2026, 1, 1, 0, 0);
        assertThrows(
                BusinessException.class,
                () -> service.summary(from, from.plusDays(40)));
    }

    private static void bind(String tenantId, String role) {
        RequestContext ctx = new RequestContext();
        ctx.setAccountId("staff-1");
        ctx.setTenantId(tenantId);
        ctx.setRoles(Set.of(role));
        RequestContextHolder.set(ctx);
    }
}
