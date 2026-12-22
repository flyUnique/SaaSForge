package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
import io.saasforge.fileparsing.port.FileParseDebugRequesterResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Rechecks registered user, tenant membership and App access; never creates a worker login session. */
public final class RequestedByFileParseDebugContextResolver implements FileParseDebugRequesterResolver {
    private final AppContextResolver apps;
    private final IamAuthenticationService authentication;
    public RequestedByFileParseDebugContextResolver(AppContextResolver apps, IamAuthenticationService authentication) {
        this.apps = Objects.requireNonNull(apps); this.authentication = Objects.requireNonNull(authentication);
    }
    @Override public SecurityContext resolve(Scope scope, Long requestedBy) {
        return authentication.createSecurityContext(requestedBy, scope.tenantId(), apps.requireAppContext(scope.sourceAppId()));
    }
}
