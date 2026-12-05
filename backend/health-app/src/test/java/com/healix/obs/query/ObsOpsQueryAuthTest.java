package com.healix.obs.query;

import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.exception.BusinessException;
import com.healix.core.identity.enums.OpsRoleEnum;
import com.healix.core.job.mapper.SysJobDefMapper;
import com.healix.obs.ObservationProperties;
import com.healix.obs.ObservationWriteSupport;
import com.healix.obs.sidecar.ObservationRuntime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** 权限：仅 SUPER_ADMIN；类别：单元（RequestContext stub）。 */
class ObsOpsQueryAuthTest {

    @AfterEach
    void clear() {
        RequestContextHolder.clear();
    }

    @Test
    void operatorRejected() {
        bind(OpsRoleEnum.OPERATOR.name());
        ObsOpsQueryService svc = service();
        BusinessException ex = assertThrows(
                BusinessException.class,
                () -> svc.overview(LocalDateTime.now().minusHours(1), LocalDateTime.now()));
        assertEquals(403, ex.getCode());
    }

    @Test
    void auditorRejected() {
        bind(OpsRoleEnum.AUDITOR.name());
        assertThrows(BusinessException.class, () -> service().settings());
    }

    @Test
    void tenantAdminStyleRoleRejected() {
        bind("TENANT_ADMIN");
        assertThrows(BusinessException.class, () -> service().settings());
    }

    @Test
    void superAdminAllowedWhenCollectionDisabled() {
        bind(OpsRoleEnum.SUPER_ADMIN.name());
        var resp = service().overview(LocalDateTime.now().minusHours(2), LocalDateTime.now());
        assertTrue(resp.note().contains("尚未启用") || resp.note().contains("未就绪") || resp.requestCount() == 0);
        assertEquals("DISABLED", resp.collectionState());
    }

    private static ObsOpsQueryService service() {
        return new ObsOpsQueryService(
                new ObservationProperties(),
                ObservationWriteSupport.disabled(),
                ObservationRuntime.disabled(),
                mock(SysJobDefMapper.class));
    }

    private static void bind(String role) {
        RequestContext ctx = new RequestContext();
        ctx.setAccountId("ops-1");
        ctx.setRoles(Set.of(role));
        RequestContextHolder.set(ctx);
    }
}
