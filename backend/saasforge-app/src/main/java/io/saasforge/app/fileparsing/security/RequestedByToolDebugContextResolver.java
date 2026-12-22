package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.tooldebug.ToolDebugScope;
import io.saasforge.fileparsing.port.tooldebug.ToolDebugRequesterResolver;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

/** Re-resolves current membership and permission; the worker never reconstructs a login session. */
public final class RequestedByToolDebugContextResolver implements ToolDebugRequesterResolver {
    private final AppContextResolver apps;
    private final IamAuthenticationService authentication;

    public RequestedByToolDebugContextResolver(AppContextResolver apps, IamAuthenticationService authentication) {
        this.apps = Objects.requireNonNull(apps);
        this.authentication = Objects.requireNonNull(authentication);
    }

    @Override
    public SecurityContext resolve(ToolDebugScope scope) {
        Objects.requireNonNull(scope, "scope");
        var app = apps.requireAppContext(scope.sourceAppId());
        if (!scope.sourceAppId().equals(app.appId())) throw new SecurityException("TOOL_DEBUG_APP_CHANGED");
        var current = authentication.createSecurityContext(scope.requestedBy(), scope.tenantId(), app);
        if (!scope.sourceAppId().equals(current.appId()) || !scope.tenantId().equals(current.tenantId())
                || current.actor().actorType() != PrincipalType.SYS_USER || !scope.requestedBy().equals(current.actor().actorId()))
            throw new SecurityException("TOOL_DEBUG_REQUESTER_CHANGED");
        return current;
    }
}
