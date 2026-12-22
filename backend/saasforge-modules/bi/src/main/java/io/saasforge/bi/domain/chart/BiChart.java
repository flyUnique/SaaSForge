package io.saasforge.bi.domain.chart;

import io.saasforge.bi.domain.version.BiContractSupport;

import java.time.Instant;

public record BiChart(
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

    public BiChart {
        BiContractSupport.requirePositive(id, "id");
        BiContractSupport.requirePositive(appId, "appId");
        requireCode(code);
        requireName(name);
        requireDescription(description);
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
            throw new IllegalArgumentException("enabled chart requires a published version");
        }
    }

    public static void requireMetadata(String name, String description) {
        requireName(name);
        requireDescription(description);
    }

    private static void requireCode(String value) {
        BiContractSupport.requireCode(value, "code");
        if (value.length() > 64) {
            throw new IllegalArgumentException("code exceeds 64 characters");
        }
    }

    private static void requireName(String value) {
        BiContractSupport.requireText(value, "name");
        if (!value.equals(value.trim()) || value.length() > 120) {
            throw new IllegalArgumentException("name is invalid");
        }
    }

    private static void requireDescription(String value) {
        if (value != null && (!value.equals(value.trim()) || value.isBlank()
                || value.length() > 500)) {
            throw new IllegalArgumentException("description is invalid");
        }
    }

    public static BiChart create(
            Long id,
            Long appId,
            String code,
            String name,
            String description,
            Long actorId,
            Instant now
    ) {
        return new BiChart(
                id, appId, code, name, description, null, false,
                actorId, actorId, now, now, 0
        );
    }

    public BiChart withInstalledState(String installedName, String installedDescription, Long versionId,
            boolean installedEnabled, Long actorId, Instant now) {
        return new BiChart(id, appId, code, installedName, installedDescription, versionId, installedEnabled,
                createdBy, actorId, createdAt, now, versionNo+1);
    }
}
