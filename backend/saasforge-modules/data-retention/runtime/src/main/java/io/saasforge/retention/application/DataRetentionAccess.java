package io.saasforge.retention.application;

import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantIds;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

final class DataRetentionAccess {

    private DataRetentionAccess() {
    }

    static void requirePlatform(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        if (context.actor().actorType() != PrincipalType.SYS_USER) {
            throw DataRetentionException.accessDenied();
        }
        if (!TenantIds.DEFAULT_PLATFORM_TENANT_ID.equals(context.tenantId())) {
            throw DataRetentionException.platformOnly();
        }
    }

    static void requireHoldManagement(SecurityContext context) {
        requirePermission(context, "maintenance:data-retention:hold");
    }

    static void requireRead(SecurityContext context) {
        requirePermission(context, "maintenance:data-retention:read");
    }

    static void requireExecute(SecurityContext context) {
        requirePermission(context, "maintenance:data-retention:execute");
    }

    private static void requirePermission(SecurityContext context, String permissionCode) {
        requirePlatform(context);
        if (!context.hasPermission(permissionCode)) {
            throw DataRetentionException.accessDenied();
        }
    }
}
