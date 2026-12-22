package io.saasforge.bi.domain.dashboard;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.time.Instant;

public record BiDashboard(
        Long id,
        Long appId,
        String code,
        String name,
        String description,
        Long currentPublishedVersionId,
        boolean enabled,
        boolean isDefault,
        int displayOrder,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public BiDashboard {
        BiContractSupport.requirePositive(id, "id");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requireCode(code, "code");
        if (code.length() > 64) {
            throw new IllegalArgumentException("code must not exceed 64 characters");
        }
        BiContractSupport.requireText(name, "name");
        if (name.length() > 120) {
            throw new IllegalArgumentException("name must not exceed 120 characters");
        }
        if (description != null) {
            BiContractSupport.requireText(description, "description");
            if (description.length() > 500) {
                throw new IllegalArgumentException(
                        "description must not exceed 500 characters");
            }
        }
        if (currentPublishedVersionId != null) {
            BiContractSupport.requirePositive(currentPublishedVersionId, "currentPublishedVersionId");
        }
        if (displayOrder < 0) {
            throw new IllegalArgumentException("displayOrder must not be negative");
        }
        BiContractSupport.requirePositive(createdBy, "createdBy");
        BiContractSupport.requirePositive(updatedBy, "updatedBy");
        BiContractSupport.requireInstant(createdAt, "createdAt");
        BiContractSupport.requireInstant(updatedAt, "updatedAt");
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
        if ((enabled || isDefault) && currentPublishedVersionId == null) {
            throw new IllegalArgumentException(
                    "enabled or default dashboard requires a published version");
        }
        if (isDefault && !enabled) {
            throw new IllegalArgumentException("default dashboard must be enabled");
        }
    }

    public static BiDashboard create(
            Long id,
            Long appId,
            String code,
            String name,
            String description,
            Long actorId,
            Instant now
    ) {
        return new BiDashboard(
                id, appId, code, name, description, null, false, false, 0,
                actorId, actorId, now, now, 0
        );
    }

    public BiDashboard withInstalledState(String installedName,String installedDescription,Long versionId,boolean installedEnabled,
            boolean installedDefault,int installedDisplayOrder,Long actorId,Instant now) {
        return new BiDashboard(id,appId,code,installedName,installedDescription,versionId,installedEnabled,installedDefault,installedDisplayOrder,
                createdBy,actorId,createdAt,now,versionNo+1);
    }
}
