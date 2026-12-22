package io.saasforge.contract.domain;

import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

public record ContractTemplate(
        Long id,
        Long appId,
        String templateCode,
        String templateName,
        String bizScene,
        ContractTemplateStatus status,
        Long currentPublishedVersionId,
        String description,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    private static final Pattern CODE_PATTERN = Pattern.compile("^[A-Z0-9][A-Z0-9_-]{1,78}[A-Z0-9]$");

    public ContractTemplate {
        id = ContractSigningDomainSupport.requirePositive(id, "id");
        appId = ContractSigningDomainSupport.requirePositive(appId, "appId");
        templateCode = normalizeCode(templateCode);
        templateName = ContractSigningDomainSupport.requireText(templateName, "templateName");
        bizScene = ContractSigningDomainSupport.requireText(bizScene, "bizScene");
        status = Objects.requireNonNull(status, "status must not be null");
        if (currentPublishedVersionId != null) {
            currentPublishedVersionId = ContractSigningDomainSupport.requirePositive(
                    currentPublishedVersionId,
                    "currentPublishedVersionId"
            );
        }
        description = ContractSigningDomainSupport.optionalText(description);
        createdBy = ContractSigningDomainSupport.requirePositive(createdBy, "createdBy");
        updatedBy = ContractSigningDomainSupport.requirePositive(updatedBy, "updatedBy");
        createdAt = ContractSigningDomainSupport.requireInstant(createdAt, "createdAt");
        updatedAt = ContractSigningDomainSupport.requireInstant(updatedAt, "updatedAt");
        ContractSigningDomainSupport.requireChronology(createdAt, updatedAt);
        versionNo = ContractSigningDomainSupport.requireNonNegative(versionNo, "versionNo");
    }

    public static ContractTemplate create(
            Long id,
            Long appId,
            String templateCode,
            String templateName,
            String bizScene,
            String description,
            Long actorId,
            Instant now
    ) {
        return new ContractTemplate(
                id,
                appId,
                templateCode,
                templateName,
                bizScene,
                ContractTemplateStatus.DRAFT,
                null,
                description,
                actorId,
                actorId,
                now,
                now,
                0
        );
    }

    public ContractTemplate publish(Long versionId, Long actorId, Instant changedAt) {
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractTemplate(
                id,
                appId,
                templateCode,
                templateName,
                bizScene,
                ContractTemplateStatus.ACTIVE,
                versionId,
                description,
                createdBy,
                actorId,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractTemplate updateDetails(
            String newTemplateName,
            String newBizScene,
            String newDescription,
            Long actorId,
            Instant changedAt
    ) {
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractTemplate(
                id,
                appId,
                templateCode,
                newTemplateName,
                newBizScene,
                status,
                currentPublishedVersionId,
                newDescription,
                createdBy,
                actorId,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractTemplate restoreInstallationState(String name, String scene, String restoredDescription,
            ContractTemplateStatus restoredStatus, Long restoredVersionId, Long actorId, Instant changedAt) {
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        Objects.requireNonNull(restoredStatus, "restoredStatus");
        if (restoredStatus == ContractTemplateStatus.ACTIVE && restoredVersionId == null) {
            throw new IllegalArgumentException("Active contract template requires a published version");
        }
        return new ContractTemplate(id, appId, templateCode, name, scene, restoredStatus, restoredVersionId,
                restoredDescription, createdBy, actorId, createdAt, transitionAt, versionNo + 1);
    }

    public ContractTemplate disable(Long actorId, Instant changedAt) {
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractTemplate(
                id,
                appId,
                templateCode,
                templateName,
                bizScene,
                ContractTemplateStatus.DISABLED,
                currentPublishedVersionId,
                description,
                createdBy,
                actorId,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    public ContractTemplate enable(Long actorId, Instant changedAt) {
        Instant transitionAt = ContractSigningDomainSupport.requireTransitionTime(changedAt, updatedAt);
        return new ContractTemplate(
                id,
                appId,
                templateCode,
                templateName,
                bizScene,
                currentPublishedVersionId == null ? ContractTemplateStatus.DRAFT : ContractTemplateStatus.ACTIVE,
                currentPublishedVersionId,
                description,
                createdBy,
                actorId,
                createdAt,
                transitionAt,
                versionNo + 1
        );
    }

    static String normalizeCode(String value) {
        String normalized = ContractSigningDomainSupport.requireText(value, "templateCode")
                .toUpperCase(Locale.ROOT);
        if (!CODE_PATTERN.matcher(normalized).matches()) {
            throw new IllegalArgumentException("templateCode has an invalid format");
        }
        return normalized;
    }
}
