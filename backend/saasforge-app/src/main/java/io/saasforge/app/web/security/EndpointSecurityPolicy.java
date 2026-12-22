package io.saasforge.app.web.security;

import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.asynctask.core.AsyncJobWritebackOperation;

import java.util.Objects;
import java.util.Set;

public record EndpointSecurityPolicy(
        boolean publicApi,
        Set<PrincipalType> principalTypes,
        Set<AuthenticationMethod> authenticationMethods,
        AsyncJobWritebackOperation asyncJobWritebackOperation,
        RequireTenantType tenantType,
        RequirePermission permission
) {
    public EndpointSecurityPolicy {
        principalTypes = Set.copyOf(Objects.requireNonNull(principalTypes, "principalTypes must not be null"));
        authenticationMethods = Set.copyOf(Objects.requireNonNull(
                authenticationMethods,
                "authenticationMethods must not be null"
        ));
    }
}
