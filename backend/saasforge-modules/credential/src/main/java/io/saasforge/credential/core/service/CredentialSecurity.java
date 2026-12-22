package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialExecution;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.MetadataMaintenanceActor;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

public final class CredentialSecurity {
    private CredentialSecurity() {
    }

    public static MetadataMaintenanceActor recordMaintainer(SecurityContext context, CredentialScope scope, String action) {
        String resource = switch (scope.ownerScope()) {
            case TENANT -> "record";
            case APP -> "app-record";
            case GLOBAL -> "platform-record";
        };
        return requireOwnerMaintenance(context, scope, "credential:" + resource + ":" + action);
    }

    public static MetadataMaintenanceActor maintainer(SecurityContext context, CredentialScope scope, String permission) {
        if (scope.ownerScope() != MetadataScope.TENANT) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPE_MISMATCH");
        }
        return requireOwnerMaintenance(context, scope, permission);
    }

    static MetadataMaintenanceActor scopedBindingMaintainer(SecurityContext context, CredentialScope scope) {
        return requireOwnerMaintenance(context, scope, "credential:" + bindingPrefix(scope) + "binding:write");
    }

    static void requireScopedMaterialUse(SecurityContext context, CredentialScope scope) {
        requireOwnerMaintenance(context, scope, "credential:" + bindingPrefix(scope) + "material:use");
    }

    static void requireCompatibleOwners(CredentialScope material, CredentialScope consumer) {
        boolean compatible = switch (material.ownerScope()) {
            case TENANT, GLOBAL -> material.equals(consumer);
            case APP -> material.appId().equals(consumer.appId());
        };
        if (!compatible) throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPE_MISMATCH");
    }

    static void requireExecutionOwner(CredentialExecution execution, CredentialScope consumer) {
        boolean compatible = switch (consumer.ownerScope()) {
            case TENANT -> consumer.appId().equals(execution.sourceAppId()) && consumer.tenantId().equals(execution.tenantId());
            case APP -> execution instanceof CredentialExecution.Platform || consumer.appId().equals(execution.sourceAppId());
            case GLOBAL -> true; // The registered adapter must verify a platform proof or an explicit cross-owner APP grant.
        };
        if (!compatible) throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPE_MISMATCH");
    }

    static MetadataMaintenanceActor sessionActor(SecurityContext context) {
        if (context == null || context.actor().actorType() != PrincipalType.SYS_USER
                || context.authMethod() != AuthenticationMethod.BEARER || context.sessionId() == null) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_MAINTAINER_REQUIRED");
        }
        return MetadataMaintenanceActor.from(context);
    }

    private static String bindingPrefix(CredentialScope scope) {
        return switch (scope.ownerScope()) {
            case TENANT -> "";
            case APP -> "app-";
            case GLOBAL -> "platform-";
        };
    }

    private static MetadataMaintenanceActor requireOwnerMaintenance(SecurityContext context, CredentialScope scope,
            String permission) {
        var actor = sessionActor(context);
        if (scope.ownerScope() != MetadataScope.TENANT
                && (!"ADMIN".equals(context.tenantContext().tenantType())
                        || (scope.ownerScope() == MetadataScope.GLOBAL && !context.isSuperAdmin()))) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_MAINTAINER_REQUIRED");
        }
        boolean matchesOwner = switch (scope.ownerScope()) {
            case TENANT -> context.appId().equals(scope.appId()) && context.tenantId().equals(scope.tenantId());
            case APP -> context.appId().equals(scope.appId());
            case GLOBAL -> true;
        };
        if (!matchesOwner) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_SCOPE_MISMATCH");
        }
        if (!context.hasPermission(permission)) {
            throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_PERMISSION_DENIED");
        }
        return actor;
    }
}
