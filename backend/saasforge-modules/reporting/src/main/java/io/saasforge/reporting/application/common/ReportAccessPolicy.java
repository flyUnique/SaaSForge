package io.saasforge.reporting.application.common;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class ReportAccessPolicy {

    private static final String ADMIN_TENANT_TYPE = "ADMIN";

    public void requireDefinitionManagement(SecurityContext context, String permissionCode) {
        requireTrustedBearerSysUser(context, permissionCode);
        if (context.isSuperAdmin()) {
            return;
        }
        if (!ADMIN_TENANT_TYPE.equals(context.tenantContext().tenantType())
                || !context.hasPermission(permissionCode)) {
            throw forbidden();
        }
    }

    /** Trusted maintenance jobs restore current IAM; their authority does not require a browser session. */
    public void requireRouteMaintenance(SecurityContext context, String permissionCode) {
        requireTrustedBearerSysUser(context, permissionCode, false);
        if (!context.isSuperAdmin() && (!ADMIN_TENANT_TYPE.equals(context.tenantContext().tenantType()) || !context.hasPermission(permissionCode))) throw forbidden();
    }

    public void requireRuntime(SecurityContext context, String permissionCode) {
        requireTrustedBearerSysUser(context, permissionCode);
        if (!context.hasPermission(permissionCode)) {
            throw forbidden();
        }
    }

    /** Trusted scheduled execution uses a freshly authorized persisted principal, without a browser session. */
    public void requireScheduledExecution(SecurityContext context) {
        requireTrustedBearerSysUser(context, ReportingPermissionCodes.EXECUTION_RUN, false);
        if (!context.hasPermission(ReportingPermissionCodes.EXECUTION_RUN)) throw forbidden();
    }

    private static void requireTrustedBearerSysUser(SecurityContext context, String permissionCode) {
        requireTrustedBearerSysUser(context, permissionCode, true);
    }

    private static void requireTrustedBearerSysUser(SecurityContext context, String permissionCode, boolean requireSession) {
        if (!ReportingPermissionCodes.all().contains(permissionCode)
                || context == null
                || context.authMethod() != AuthenticationMethod.BEARER
                || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || context.actor().actorId() == null
                || context.actor().actorId() <= 0
                || context.appId() == null
                || context.appId() <= 0
                || context.tenantId() == null
                || context.tenantId() <= 0
                || (requireSession && (context.sessionId() == null || context.sessionId() <= 0))) {
            throw forbidden();
        }
    }

    private static ReportingRuntimeException forbidden() {
        return new ReportingRuntimeException(ReportingErrorCode.FORBIDDEN, "REPORT_FORBIDDEN");
    }
}
