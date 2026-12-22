package io.saasforge.iam.core.initialization;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record IamTenantAppInitializationTemplateVersion(
        Long versionId,
        Long templateId,
        Long appId,
        long versionNo,
        IamTenantAppInitializationVersionStatus status,
        String description,
        List<IamTenantAppInitializationRoleDefinition> roles,
        List<IamTenantAppInitializationDataScopeDefinition> dataScopes,
        List<IamTenantAppInitializationRolePermissionGrantDefinition> rolePermissionGrants,
        List<IamTenantAppInitializationRoleDataScopeGrantDefinition> roleDataScopeGrants,
        PrincipalType createdByType,
        Long createdById,
        Instant createdAt,
        Instant publishedAt
) {
    public IamTenantAppInitializationTemplateVersion {
        Objects.requireNonNull(versionId, "versionId must not be null");
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        Objects.requireNonNull(status, "status must not be null");
        roles = List.copyOf(Objects.requireNonNull(roles, "roles must not be null"));
        dataScopes = List.copyOf(Objects.requireNonNull(dataScopes, "dataScopes must not be null"));
        rolePermissionGrants = List.copyOf(Objects.requireNonNull(
                rolePermissionGrants,
                "rolePermissionGrants must not be null"
        ));
        roleDataScopeGrants = List.copyOf(Objects.requireNonNull(
                roleDataScopeGrants,
                "roleDataScopeGrants must not be null"
        ));
        Objects.requireNonNull(createdByType, "createdByType must not be null");
        IamTenantAppInitializationTemplate.requirePrincipalId(createdByType, createdById, "createdById");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
    }

    public IamTenantAppInitializationTemplateVersion withStatus(
            IamTenantAppInitializationVersionStatus nextStatus,
            Instant now
    ) {
        return new IamTenantAppInitializationTemplateVersion(
                versionId,
                templateId,
                appId,
                versionNo,
                nextStatus,
                description,
                roles,
                dataScopes,
                rolePermissionGrants,
                roleDataScopeGrants,
                createdByType,
                createdById,
                createdAt,
                nextStatus == IamTenantAppInitializationVersionStatus.PUBLISHED ? now : publishedAt
        );
    }
}
