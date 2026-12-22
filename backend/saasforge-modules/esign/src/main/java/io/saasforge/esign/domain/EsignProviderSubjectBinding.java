package io.saasforge.esign.domain;

import java.time.Instant;
import java.util.Objects;

public record EsignProviderSubjectBinding(
        Long id,
        Long appId,
        EsignProvider provider,
        EsignProviderSubjectType subjectType,
        String subjectId,
        String providerAccountId,
        String providerOrganizationId,
        EsignProviderBindingStatus status,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {

    public EsignProviderSubjectBinding {
        requirePositive(id, "id");
        requirePositive(appId, "appId");
        Objects.requireNonNull(provider, "provider must not be null");
        Objects.requireNonNull(subjectType, "subjectType must not be null");
        subjectId = requireText(subjectId, "subjectId");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not be before createdAt");
        }
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        providerAccountId = optionalText(providerAccountId);
        providerOrganizationId = optionalText(providerOrganizationId);
        if (subjectType == EsignProviderSubjectType.SIGNER_PROFILE
                && (providerAccountId == null || providerOrganizationId != null)) {
            throw new IllegalArgumentException("signer profile binding requires only providerAccountId");
        }
        if (subjectType == EsignProviderSubjectType.SIGNING_ENTITY
                && (providerOrganizationId == null || providerAccountId != null)) {
            throw new IllegalArgumentException("signing entity binding requires only providerOrganizationId");
        }
    }

    public static EsignProviderSubjectBinding create(
            Long id,
            Long appId,
            EsignProvider provider,
            EsignProviderSubjectType subjectType,
            String subjectId,
            String providerAccountId,
            String providerOrganizationId,
            EsignProviderBindingStatus status,
            Instant now
    ) {
        return new EsignProviderSubjectBinding(
                id, appId, provider, subjectType, subjectId, providerAccountId, providerOrganizationId,
                status, now, now, 0L
        );
    }

    public EsignProviderSubjectBinding update(
            String nextProviderAccountId,
            String nextProviderOrganizationId,
            EsignProviderBindingStatus nextStatus,
            Instant now
    ) {
        return new EsignProviderSubjectBinding(
                id, appId, provider, subjectType, subjectId, nextProviderAccountId, nextProviderOrganizationId,
                nextStatus, createdAt, now, versionNo + 1
        );
    }

    @Override
    public String toString() {
        return "EsignProviderSubjectBinding[id=" + id + ", appId=" + appId + ", provider=" + provider
                + ", subjectType=" + subjectType + ", subjectId=" + subjectId
                + ", providerAccountId=<redacted>, providerOrganizationId=<redacted>, status=" + status
                + ", versionNo=" + versionNo + "]";
    }

    private static void requirePositive(Long value, String name) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }

    private static String requireText(String value, String name) {
        String normalized = optionalText(value);
        if (normalized == null) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return normalized;
    }

    private static String optionalText(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
