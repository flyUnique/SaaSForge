package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Objects;

public record EsignProviderSealBinding(
        Long id,
        Long appId,
        EsignProvider provider,
        Long sealProfileId,
        String providerSealId,
        EsignProviderBindingStatus status,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public EsignProviderSealBinding {
        requirePositive(id, "id");
        requirePositive(appId, "appId");
        requirePositive(sealProfileId, "sealProfileId");
        Objects.requireNonNull(provider, "provider must not be null");
        providerSealId = requireText(providerSealId, "providerSealId");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not be before createdAt");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
    }

    public static EsignProviderSealBinding create(
            Long id,
            Long appId,
            EsignProvider provider,
            Long sealProfileId,
            String providerSealId,
            EsignProviderBindingStatus status,
            Instant now
    ) {
        return new EsignProviderSealBinding(
                id, appId, provider, sealProfileId, providerSealId, status, now, now, 0L
        );
    }

    public EsignProviderSealBinding update(
            String nextProviderSealId,
            EsignProviderBindingStatus nextStatus,
            Instant now
    ) {
        return new EsignProviderSealBinding(
                id, appId, provider, sealProfileId, nextProviderSealId, nextStatus, createdAt, now, versionNo + 1
        );
    }

    @Override
    public String toString() {
        return "EsignProviderSealBinding[id=" + id + ", appId=" + appId + ", provider=" + provider
                + ", sealProfileId=" + sealProfileId + ", providerSealId=<redacted>, status=" + status
                + ", versionNo=" + versionNo + "]";
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }
}
