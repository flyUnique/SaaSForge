package io.saasforge.verification.domain;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

public record VerificationGrant(
        Long id,
        Long tenantId,
        Long sourceAppId,
        VerificationGrantType grantType,
        Long parentGrantId,
        VerificationPurpose purpose,
        String grantCodeHash,
        Set<String> scopes,
        VerificationGrantStatus status,
        Instant expiresAt,
        Instant usedAt,
        Instant revokedAt,
        String issuedByType,
        String issuedById,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
    public VerificationGrant {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(sourceAppId, "sourceAppId must not be null");
        Objects.requireNonNull(grantType, "grantType must not be null");
        Objects.requireNonNull(purpose, "purpose must not be null");
        grantCodeHash = status == VerificationGrantStatus.ACTIVE
                ? requireText(grantCodeHash, "grantCodeHash", 128)
                : trimToNull(grantCodeHash, 128, "grantCodeHash");
        scopes = Set.copyOf(Objects.requireNonNull(scopes, "scopes must not be null"));
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
        issuedByType = requireText(issuedByType, "issuedByType", 30);
        issuedById = requireText(issuedById, "issuedById", 100);
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        if (grantType == VerificationGrantType.SESSION) {
            Objects.requireNonNull(parentGrantId, "parentGrantId must not be null");
        } else if (parentGrantId != null) {
            throw new IllegalArgumentException("parentGrantId must be null for " + grantType);
        }
    }

    private static String trimToNull(String value, int maxLength, String fieldName) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " is too long");
        }
        return normalized;
    }

    public static VerificationGrant active(
            Long id,
            Long tenantId,
            Long sourceAppId,
            VerificationPurpose purpose,
            String grantCodeHash,
            Set<String> scopes,
            Instant expiresAt,
            String issuedByType,
            String issuedById,
            Instant now
    ) {
        return direct(
                id,
                tenantId,
                sourceAppId,
                purpose,
                grantCodeHash,
                scopes,
                expiresAt,
                issuedByType,
                issuedById,
                now
        );
    }

    public static VerificationGrant entry(
            Long id,
            Long tenantId,
            Long sourceAppId,
            VerificationPurpose purpose,
            String grantCodeHash,
            Set<String> scopes,
            Instant expiresAt,
            String issuedByType,
            String issuedById,
            Instant now
    ) {
        return createActive(
                id,
                tenantId,
                sourceAppId,
                VerificationGrantType.ENTRY,
                null,
                purpose,
                grantCodeHash,
                scopes,
                expiresAt,
                issuedByType,
                issuedById,
                now
        );
    }

    public static VerificationGrant session(
            Long id,
            Long tenantId,
            Long sourceAppId,
            Long parentGrantId,
            VerificationPurpose purpose,
            String grantCodeHash,
            Set<String> scopes,
            Instant expiresAt,
            String issuedByType,
            String issuedById,
            Instant now
    ) {
        return createActive(
                id,
                tenantId,
                sourceAppId,
                VerificationGrantType.SESSION,
                parentGrantId,
                purpose,
                grantCodeHash,
                scopes,
                expiresAt,
                issuedByType,
                issuedById,
                now
        );
    }

    public static VerificationGrant direct(
            Long id,
            Long tenantId,
            Long sourceAppId,
            VerificationPurpose purpose,
            String grantCodeHash,
            Set<String> scopes,
            Instant expiresAt,
            String issuedByType,
            String issuedById,
            Instant now
    ) {
        return createActive(
                id,
                tenantId,
                sourceAppId,
                VerificationGrantType.DIRECT,
                null,
                purpose,
                grantCodeHash,
                scopes,
                expiresAt,
                issuedByType,
                issuedById,
                now
        );
    }

    private static VerificationGrant createActive(
            Long id,
            Long tenantId,
            Long sourceAppId,
            VerificationGrantType grantType,
            Long parentGrantId,
            VerificationPurpose purpose,
            String grantCodeHash,
            Set<String> scopes,
            Instant expiresAt,
            String issuedByType,
            String issuedById,
            Instant now
    ) {
        return new VerificationGrant(
                id,
                tenantId,
                sourceAppId,
                grantType,
                parentGrantId,
                purpose,
                grantCodeHash,
                scopes,
                VerificationGrantStatus.ACTIVE,
                expiresAt,
                null,
                null,
                issuedByType,
                issuedById,
                now,
                now,
                0
        );
    }

    public boolean allows(VerificationPurpose requestedPurpose, String scope, Instant now) {
        Objects.requireNonNull(requestedPurpose, "requestedPurpose must not be null");
        Objects.requireNonNull(now, "now must not be null");
        return activeAt(now)
                && purpose.equals(requestedPurpose)
                && scopes.contains(scope);
    }

    public boolean activeAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return status == VerificationGrantStatus.ACTIVE && now.isBefore(expiresAt);
    }

    public VerificationGrant markUsed(Instant now) {
        if (status != VerificationGrantStatus.ACTIVE) {
            throw new IllegalStateException("grant is not active");
        }
        return copy(VerificationGrantStatus.USED, now, revokedAt, now);
    }

    public VerificationGrant markExpired(Instant now) {
        if (status != VerificationGrantStatus.ACTIVE) {
            throw new IllegalStateException("grant is not active");
        }
        return copy(VerificationGrantStatus.EXPIRED, usedAt, revokedAt, now);
    }

    public VerificationGrant markRevoked(Instant now) {
        if (status != VerificationGrantStatus.ACTIVE) {
            throw new IllegalStateException("grant is not active");
        }
        return copy(VerificationGrantStatus.REVOKED, usedAt, now, now);
    }

    private VerificationGrant copy(
            VerificationGrantStatus nextStatus,
            Instant nextUsedAt,
            Instant nextRevokedAt,
            Instant now
    ) {
        return new VerificationGrant(
                id,
                tenantId,
                sourceAppId,
                grantType,
                parentGrantId,
                purpose,
                grantCodeHash,
                scopes,
                nextStatus,
                expiresAt,
                nextUsedAt,
                nextRevokedAt,
                issuedByType,
                issuedById,
                createdAt,
                now,
                versionNo + 1
        );
    }

    private static String requireText(String value, String field, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        String normalized = value.trim();
        if (normalized.length() > maxLength) {
            throw new IllegalArgumentException(field + " must not exceed " + maxLength + " characters");
        }
        return normalized;
    }
}
