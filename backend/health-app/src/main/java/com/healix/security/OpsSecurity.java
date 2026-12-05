package com.healix.security;

import com.healix.common.context.RequestContext;
import com.healix.common.context.RequestContextHolder;
import com.healix.common.exception.BusinessException;
import com.healix.core.identity.enums.OpsRoleEnum;

import java.util.Set;

/** Ops 观测等敏感接口的超级管理员校验。 */
public final class OpsSecurity {

    private OpsSecurity() {}

    public static void requireSuperAdmin() {
        SecurityUtils.requireContext();
        if (!currentRoles().contains(OpsRoleEnum.SUPER_ADMIN.name())) {
            throw new BusinessException(403, "需要超级管理员权限");
        }
    }

    public static Set<String> currentRoles() {
        RequestContext ctx = RequestContextHolder.get();
        if (ctx == null || ctx.getRoles() == null) {
            return Set.of();
        }
        return ctx.getRoles();
    }
}
