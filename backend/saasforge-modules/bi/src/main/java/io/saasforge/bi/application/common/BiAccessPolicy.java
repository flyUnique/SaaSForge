package io.saasforge.bi.application.common;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Arrays;
import java.util.Objects;

public final class BiAccessPolicy {

    private static final String ADMIN_TENANT_TYPE = "ADMIN";

    public void requireControlPlane(SecurityContext context, String permissionCode) {
        requireControlPlane(context, new String[] {permissionCode});
    }

    public void requireControlPlane(SecurityContext context, String... permissionCodes) {
        requireTrustedBearerSysUser(context);
        if (context.isSuperAdmin()) {
            return;
        }
        if (context.tenantContext() == null
                || !ADMIN_TENANT_TYPE.equals(context.tenantContext().tenantType())) {
            throw denied(BiErrorCode.BI_CONTROL_PLANE_DENIED);
        }
        if (permissionCodes == null || permissionCodes.length == 0
                || Arrays.stream(permissionCodes)
                .filter(Objects::nonNull)
                .noneMatch(context::hasPermission)) {
            throw denied(BiErrorCode.BI_PERMISSION_DENIED);
        }
    }

    public void requireTrustedBearerSysUser(SecurityContext context) {
        if (context == null
                || context.authMethod() != AuthenticationMethod.BEARER
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0
                || context.appId() == null
                || context.appId() <= 0) {
            throw denied(BiErrorCode.BI_CONTROL_PLANE_DENIED);
        }
    }

    private static BiRuntimeException denied(BiErrorCode code) {
        return BiException.forbidden(code);
    }
}
