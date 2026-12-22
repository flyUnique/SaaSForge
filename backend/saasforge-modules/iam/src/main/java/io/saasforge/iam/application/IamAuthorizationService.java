package io.saasforge.iam.application;

import io.saasforge.iam.core.access.IamPermissionStatus;
import io.saasforge.iam.core.access.IamPermissionType;
import io.saasforge.iam.port.IamAccessRepository;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.AuthorizationPort;
import io.saasforge.security.AuthorizationRequest;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PermissionDecision;
import io.saasforge.security.SecurityContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Objects;

public class IamAuthorizationService implements AuthorizationPort {

    private static final Logger log = LoggerFactory.getLogger(IamAuthorizationService.class);

    private final IamAccessRepository catalog;

    public IamAuthorizationService(IamAccessRepository catalog) {
        this.catalog = Objects.requireNonNull(catalog, "permission catalog must not be null");
    }

    @Override
    public PermissionDecision authorize(SecurityContext context, AuthorizationRequest request) {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(request, "request must not be null");
        if (request.resourceTenantId() != null && !request.resourceTenantId().equals(context.tenantId())) {
            return PermissionDecision.denied("AUTH_FORBIDDEN", "resource is outside the current tenant");
        }
        if (context.isSuperAdmin()) {
            return PermissionDecision.allowed();
        }
        if (request.requiredScope() == DataScopeType.ASSIGNED) {
            return PermissionDecision.denied("AUTH_FORBIDDEN", "assignment requires a resource-specific evaluator");
        }
        var action = catalog.findPermissionForMetadataOwner(
                MetadataScope.TENANT, context.appId(), context.tenantId(), request.permissionCode());
        if (action.isEmpty() || action.get().permissionType() != IamPermissionType.API
                || action.get().status() != IamPermissionStatus.ACTIVE
                || (context.authMethod() == AuthenticationMethod.API_KEY && !action.get().apiKeyEnabled())) {
            return PermissionDecision.denied("AUTH_FORBIDDEN", "server action permission is not currently available");
        }
        if (!context.hasPermission(request.permissionCode())) {
            log.warn(
                    "iamAuthorizationDenied tenantId={} principalType={} principalId={} permissionCode={} traceId={}",
                    context.tenantId(),
                    context.actor().actorType(),
                    context.actor().actorId(),
                    request.permissionCode(),
                    context.traceId()
            );
            return PermissionDecision.denied("AUTH_FORBIDDEN", "missing permission: " + request.permissionCode());
        }
        if (request.requiredScope() != null && !context.hasDataScope(request.resourceCode(), request.requiredScope())) {
            log.warn(
                    "iamAuthorizationDataScopeDenied tenantId={} principalType={} principalId={} permissionCode={} resourceCode={} requiredScope={} traceId={}",
                    context.tenantId(),
                    context.actor().actorType(),
                    context.actor().actorId(),
                    request.permissionCode(),
                    request.resourceCode(),
                    request.requiredScope(),
                    context.traceId()
            );
            return PermissionDecision.denied(
                    "AUTH_FORBIDDEN",
                    "missing data scope: " + request.resourceCode() + ":" + request.requiredScope()
            );
        }
        return PermissionDecision.allowed();
    }
}
