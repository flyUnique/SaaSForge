package io.saasforge.iam.application.directory;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.iam.core.directory.DirectorySourceDefinition;
import io.saasforge.iam.port.directory.DirectorySourceRegistry;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public final class DirectoryManagementAuthorization {
    private final DirectorySourceRegistry sources;
    private final AuthorizationPort authorization;

    public DirectoryManagementAuthorization(DirectorySourceRegistry sources, AuthorizationPort authorization) {
        this.sources = Objects.requireNonNull(sources);
        this.authorization = Objects.requireNonNull(authorization);
    }

    public DirectorySourceDefinition require(SecurityContext context, String sourceCode, String action) {
        requireControlPlane(context, action);
        var source = sources.source(sourceCode);
        if (!source.managementAppCodes().contains(context.appContext().appCode())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "DIRECTORY_SOURCE_FORBIDDEN", "Directory source is unavailable to this App");
        }
        return source;
    }

    public void requireControlPlane(SecurityContext context, String action) {
        Objects.requireNonNull(context, "context");
        if (context.actor().actorType() != PrincipalType.SYS_USER || context.authMethod() != AuthenticationMethod.BEARER
                || !"ADMIN".equals(context.tenantContext().tenantType())) {
            throw new ApplicationException(ErrorType.FORBIDDEN, "DIRECTORY_ADMIN_REQUIRED", "Directory management requires an administrator session");
        }
        var decision = authorization.authorize(context, new AuthorizationRequest("iam:identity-sync:" + action, "iam:identity-sync"));
        if (!decision.isAllowed()) {
            throw new ApplicationException(ErrorType.FORBIDDEN, decision.errorCode(), decision.message());
        }
    }
}
