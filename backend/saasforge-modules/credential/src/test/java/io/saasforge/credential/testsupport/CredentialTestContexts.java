package io.saasforge.credential.testsupport;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityRoles;
import io.saasforge.security.TenantContext;

import java.util.List;
import java.util.Set;

public final class CredentialTestContexts {
    private CredentialTestContexts() {
    }

    public static SecurityContext user(CredentialScope scope) {
        return context(scope, Set.of("credential:record:*", "credential:binding:write", "credential:material:use"));
    }

    public static SecurityContext readOnly(CredentialScope scope) {
        return context(scope, Set.of("credential:record:read"));
    }

    public static SecurityContext admin(Long appId, boolean superAdmin, Set<String> permissions) {
        return new SecurityContext(new TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "test-app", "Test App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 101L, "Maintainer", "INTERNAL"),
                superAdmin ? Set.of(SecurityRoles.SUPER_ADMIN) : Set.of(), permissions, List.of(),
                "credential-test").withSessionId(901L);
    }

    private static SecurityContext context(CredentialScope scope, Set<String> permissions) {
        return new SecurityContext(new TenantContext(scope.tenantId(), "tenant", "ORGANIZATION", "Tenant", scope.tenantId()),
                new AppContext(scope.appId(), "test-app", "Test App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 101L, "Maintainer", "INTERNAL"),
                Set.of(), permissions, List.of(), "credential-test").withSessionId(901L);
    }
}
