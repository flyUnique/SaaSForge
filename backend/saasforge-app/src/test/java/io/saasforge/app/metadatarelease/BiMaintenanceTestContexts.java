package io.saasforge.app.metadatarelease;

import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;

/** Test-only authenticated operator selection; App, tenant and granted scope stay explicit. */
final class BiMaintenanceTestContexts {
    private BiMaintenanceTestContexts() { }

    static SecurityContext withActor(SecurityContext trusted, long actorId) {
        return new SecurityContext(trusted.tenantContext(), trusted.appContext(),
                new SecurityActor(PrincipalType.SYS_USER, actorId, "Actual maintainer", "INTERNAL"),
                trusted.roleCodes(), trusted.permissionCodes(), trusted.dataScopes(), "bi-row-audit-" + actorId)
                .withSessionId(trusted.sessionId());
    }
}
