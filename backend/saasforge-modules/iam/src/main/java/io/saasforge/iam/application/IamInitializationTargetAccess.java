package io.saasforge.iam.application;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

/** Explicit PLATFORM administration authority; ALL alone never grants access across Apps. */
public final class IamInitializationTargetAccess {
    private IamInitializationTargetAccess() { }
    public static void require(SecurityContext context, Long targetAppId, String action) {
        if (targetAppId == null || targetAppId <= 0 || context == null
                || context.appId() == null || context.appId() <= 0 || context.tenantId() == null || context.tenantId() <= 0
                || context.authMethod() != AuthenticationMethod.BEARER || context.actor() == null
                || context.actor().actorType() != PrincipalType.SYS_USER
                || !"ADMIN".equals(context.tenantContext().tenantType())
                || !context.hasPermission("iam:tenant-initialization:" + action)
                || !context.hasDataScope("iam:tenant-initialization", DataScopeType.ALL)
                || (!targetAppId.equals(context.appId()) && !context.isSuperAdmin())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "IAM_INITIALIZATION_ACCESS_DENIED", "Target App administration denied");
        }
    }
}
