package io.saasforge.sharelink.domain;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;

public record ResourceShareLink(
        Long id,
        Long appId,
        String appCode,
        String appName,
        Long tenantId,
        String tenantCode,
        String tenantType,
        String tenantName,
        String scenario,
        String resourceType,
        String resourceCode,
        Long resourceVersionId,
        Integer resourceRevision,
        String tokenHash,
        ResourceShareLinkStatus status,
        Instant expiresAt,
        Long createdBy,
        Long revokedBy,
        Instant createdAt,
        Instant updatedAt,
        Instant revokedAt,
        Long versionNo,
        Map<String, Object> extensionPayload
) {

    private static final int MAX_CODE_LENGTH = 120;
    private static final int MAX_LABEL_LENGTH = 120;

    public ResourceShareLink {
        requirePositive(id, "id");
        requirePositive(appId, "appId");
        appCode = requireText(appCode, "appCode", MAX_LABEL_LENGTH);
        appName = requireText(appName, "appName", MAX_LABEL_LENGTH);
        requirePositive(tenantId, "tenantId");
        tenantCode = requireText(tenantCode, "tenantCode", MAX_LABEL_LENGTH);
        tenantType = requireText(tenantType, "tenantType", MAX_LABEL_LENGTH);
        tenantName = requireText(tenantName, "tenantName", MAX_LABEL_LENGTH);
        scenario = requireToken(scenario, "scenario");
        resourceType = requireToken(resourceType, "resourceType");
        resourceCode = requireText(resourceCode, "resourceCode", MAX_CODE_LENGTH);
        if (resourceVersionId != null) {
            requirePositive(resourceVersionId, "resourceVersionId");
        }
        if (resourceRevision != null && resourceRevision <= 0) {
            throw new IllegalArgumentException("resourceRevision must be positive");
        }
        if (tokenHash == null || !tokenHash.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("tokenHash must be a lowercase SHA-256 value");
        }
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(expiresAt, "expiresAt");
        requirePositive(createdBy, "createdBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        if (updatedAt.isBefore(createdAt)) {
            throw new IllegalArgumentException("updatedAt must not precede createdAt");
        }
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }
        if (status == ResourceShareLinkStatus.REVOKED) {
            requirePositive(revokedBy, "revokedBy");
            Objects.requireNonNull(revokedAt, "revokedAt");
            if (revokedAt.isBefore(createdAt)) {
                throw new IllegalArgumentException("revokedAt must not precede createdAt");
            }
        } else if (revokedBy != null || revokedAt != null) {
            throw new IllegalArgumentException("active share links must not have revocation audit");
        }
        if (versionNo == null || versionNo < 0) {
            throw new IllegalArgumentException("versionNo must not be negative");
        }
        extensionPayload = ResourceShareExtensionPayloads.normalize(extensionPayload);
    }

    public boolean activeAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return status == ResourceShareLinkStatus.ACTIVE && expiresAt.isAfter(now);
    }

    private static String requireToken(String value, String fieldName) {
        String text = requireText(value, fieldName, 64);
        if (!text.matches("[A-Z][A-Z0-9_]{0,63}")) {
            throw new IllegalArgumentException(fieldName + " must be an uppercase token");
        }
        return text;
    }

    private static String requireText(String value, String fieldName, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLength) {
            throw new IllegalArgumentException(fieldName + " is too long");
        }
        return trimmed;
    }

    private static void requirePositive(Long value, String fieldName) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(fieldName + " must be positive");
        }
    }
}
