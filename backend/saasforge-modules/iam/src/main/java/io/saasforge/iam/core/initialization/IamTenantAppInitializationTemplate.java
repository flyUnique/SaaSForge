package io.saasforge.iam.core.initialization;

import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record IamTenantAppInitializationTemplate(
        Long templateId,
        Long appId,
        String templateCode,
        String templateName,
        IamTenantAppInitializationTemplateStatus status,
        Long activeVersionId,
        String description,
        PrincipalType createdByType,
        Long createdById,
        PrincipalType updatedByType,
        Long updatedById,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public IamTenantAppInitializationTemplate {
        Objects.requireNonNull(templateId, "templateId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        templateCode = IamTenantAppInitializationRoleDefinition.requireText(templateCode, "templateCode must not be blank");
        templateName = IamTenantAppInitializationRoleDefinition.requireText(templateName, "templateName must not be blank");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdByType, "createdByType must not be null");
        requirePrincipalId(createdByType, createdById, "createdById");
        Objects.requireNonNull(updatedByType, "updatedByType must not be null");
        requirePrincipalId(updatedByType, updatedById, "updatedById");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public IamTenantAppInitializationTemplate withActiveVersion(Long versionId, Instant now) {
        return withActiveVersion(versionId, updatedByType, updatedById, now);
    }

    public IamTenantAppInitializationTemplate withActiveVersion(
            Long versionId,
            PrincipalType nextUpdatedByType,
            Long nextUpdatedById,
            Instant now
    ) {
        Objects.requireNonNull(nextUpdatedByType, "nextUpdatedByType must not be null");
        requirePrincipalId(nextUpdatedByType, nextUpdatedById, "nextUpdatedById");
        return new IamTenantAppInitializationTemplate(
                templateId,
                appId,
                templateCode,
                templateName,
                IamTenantAppInitializationTemplateStatus.ACTIVE,
                versionId,
                description,
                createdByType,
                createdById,
                nextUpdatedByType,
                nextUpdatedById,
                createdAt,
                now,
                versionNo + 1
        );
    }

    static void requirePrincipalId(PrincipalType type, Long id, String fieldName) {
        if (type != PrincipalType.SYSTEM && id == null) {
            throw new IllegalArgumentException(fieldName + " must not be null");
        }
    }
}
