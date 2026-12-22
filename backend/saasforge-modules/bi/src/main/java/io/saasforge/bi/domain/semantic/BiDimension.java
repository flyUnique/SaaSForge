package io.saasforge.bi.domain.semantic;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.time.Instant;

public record BiDimension(
        Long id,
        Long appId,
        Long datasetId,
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

    public BiDimension {
        BiContractSupport.requirePositive(id, "id");
        BiContractSupport.requirePositive(appId, "appId");
        BiContractSupport.requirePositive(datasetId, "datasetId");
        BiSemanticText.requireCode(code);
        BiSemanticText.requireName(name);
        BiSemanticText.requireDescription(description);
        if (currentPublishedVersionId != null) {
            BiContractSupport.requirePositive(currentPublishedVersionId, "currentPublishedVersionId");
        }
        BiContractSupport.requirePositive(createdBy, "createdBy");
        BiContractSupport.requirePositive(updatedBy, "updatedBy");
        BiContractSupport.requireInstant(createdAt, "createdAt");
        BiContractSupport.requireInstant(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not precede createdAt");
        }
        BiContractSupport.requireNonNegative(versionNo, "versionNo");
        if (enabled && currentPublishedVersionId == null) {
            throw new IllegalArgumentException("enabled dimension requires a published version");
        }
    }

    public BiDimension withInstalledState(String name, String description, Long publishedVersionId,
            boolean enabled, Long actorId, Instant now) {
        if (now.isBefore(updatedAt)) throw new IllegalArgumentException("updatedAt cannot move backwards");
        return new BiDimension(id, appId, datasetId, code, name, description, publishedVersionId, enabled,
                createdBy, actorId, createdAt, now, versionNo + 1);
    }

    public static BiDimension create(
            Long id,
            Long appId,
            Long datasetId,
            String code,
            String name,
            String description,
            Long actorId,
            Instant now
    ) {
        return new BiDimension(
                id, appId, datasetId, code, name, description, null, false,
                actorId, actorId, now, now, 0
        );
    }
}
