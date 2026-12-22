package io.saasforge.bi.domain.dataset;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.time.Instant;

public record BiDataset(
        Long id,
        Long appId,
        String code,
        String name,
        String description,
        Long currentPublishedVersionId,
        boolean enabled,
        Long createdBy,
        Long updatedBy,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public BiDataset {
        BiContractSupport.requirePositive(id, "id");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requireCode(code, "code");
        BiContractSupport.requireText(name, "name");
        if (currentPublishedVersionId != null) {
            BiContractSupport.requirePositive(currentPublishedVersionId, "currentPublishedVersionId");
        }
        BiContractSupport.requirePositive(createdBy, "createdBy");
        BiContractSupport.requirePositive(updatedBy, "updatedBy");
        BiContractSupport.requireInstant(createdAt, "createdAt");
        BiContractSupport.requireInstant(updatedAt, "updatedAt");
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
        if (enabled && currentPublishedVersionId == null) {
            throw new IllegalArgumentException("enabled dataset requires a published version");
        }
    }

    public BiDataset withPublishedVersion(Long publishedVersionId, boolean enabled, Long actorId, Instant now) {
        if (now.isBefore(updatedAt)) throw new IllegalArgumentException("updatedAt cannot move backwards");
        return new BiDataset(id, appId, code, name, description, publishedVersionId, enabled,
                createdBy, actorId, createdAt, now, versionNo + 1);
    }

    public BiDataset withInstalledState(String name, String description, Long publishedVersionId,
            boolean enabled, Long actorId, Instant now) {
        if (now.isBefore(updatedAt)) throw new IllegalArgumentException("updatedAt cannot move backwards");
        return new BiDataset(id, appId, code, name, description, publishedVersionId, enabled,
                createdBy, actorId, createdAt, now, versionNo + 1);
    }

    public static BiDataset create(
            Long id,
            Long appId,
            String code,
            String name,
            String description,
            Long actorId,
            Instant now
    ) {
        return new BiDataset(
                id, appId, code, name, description, null, false,
                actorId, actorId, now, now, 0
        );
    }
}
