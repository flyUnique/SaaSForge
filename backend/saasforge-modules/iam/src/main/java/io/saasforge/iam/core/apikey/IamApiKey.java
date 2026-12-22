package io.saasforge.iam.core.apikey;

import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record IamApiKey(
        Long tenantId,
        Long appId,
        Long apiKeyId,
        Long userId,
        String keyName,
        String keyPrefix,
        String keyLast4,
        String keyHash,
        IamApiKeyType keyType,
        String scenarioCode,
        String noExpiryReason,
        IamApiKeyStatus status,
        Set<String> permissionCodes,
        Set<String> allowedIpCidrs,
        Instant expiresAt,
        Instant lastUsedAt,
        String lastUsedIp,
        Instant lastFailedAt,
        Instant lastRiskAt,
        String riskLevel,
        String riskSummary,
        int failureCount,
        int resetCount,
        Instant lastResetAt,
        Long createdBy,
        Instant createdAt,
        Instant updatedAt,
        Instant revokedAt,
        Long revokedBy
) {
    public IamApiKey {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(appId, "appId must not be null");
        if (appId <= 0) {
            throw new IllegalArgumentException("appId must be positive");
        }
        Objects.requireNonNull(apiKeyId, "apiKeyId must not be null");
        Objects.requireNonNull(userId, "userId must not be null");
        requireText(keyName, "keyName must not be blank");
        requireText(keyPrefix, "keyPrefix must not be blank");
        requireText(keyLast4, "keyLast4 must not be blank");
        requireText(keyHash, "keyHash must not be blank");
        Objects.requireNonNull(keyType, "keyType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        permissionCodes = immutableOrdered(permissionCodes, "permissionCodes must not be null");
        allowedIpCidrs = immutableOrdered(allowedIpCidrs, "allowedIpCidrs must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        if (keyType == IamApiKeyType.SHORT_TERM && expiresAt == null) {
            throw new IllegalArgumentException("expiresAt must not be null for short-term key");
        }
        if (keyType == IamApiKeyType.SCENARIO) {
            requireText(scenarioCode, "scenarioCode must not be blank for scenario key");
        }
        if (keyType == IamApiKeyType.NO_EXPIRY) {
            requireText(scenarioCode, "scenarioCode must not be blank for no-expiry key");
            requireText(noExpiryReason, "noExpiryReason must not be blank for no-expiry key");
            if (expiresAt != null) {
                throw new IllegalArgumentException("expiresAt must be null for no-expiry key");
            }
        }
        if (failureCount < 0) {
            throw new IllegalArgumentException("failureCount must not be negative");
        }
        if (resetCount < 0) {
            throw new IllegalArgumentException("resetCount must not be negative");
        }
    }

    public boolean isExpiredAt(Instant now) {
        Objects.requireNonNull(now, "now must not be null");
        return expiresAt != null && !expiresAt.isAfter(now);
    }

    public boolean allowsSourceIp(String sourceIp) {
        if (allowedIpCidrs.isEmpty() || sourceIp == null || sourceIp.isBlank()) {
            return true;
        }
        return allowedIpCidrs.stream().anyMatch(cidr -> matchesCidr(cidr, sourceIp));
    }

    public IamApiKey withSuccessfulUse(Instant usedAt, String sourceIp) {
        return new IamApiKey(
                tenantId,
                appId,
                apiKeyId,
                userId,
                keyName,
                keyPrefix,
                keyLast4,
                keyHash,
                keyType,
                scenarioCode,
                noExpiryReason,
                status,
                permissionCodes,
                allowedIpCidrs,
                expiresAt,
                Objects.requireNonNull(usedAt, "usedAt must not be null"),
                sourceIp,
                lastFailedAt,
                lastRiskAt,
                riskLevel,
                riskSummary,
                0,
                resetCount,
                lastResetAt,
                createdBy,
                createdAt,
                usedAt,
                revokedAt,
                revokedBy
        );
    }

    public IamApiKey withFailedUse(Instant failedAt, String sourceIp, String summary) {
        return new IamApiKey(
                tenantId,
                appId,
                apiKeyId,
                userId,
                keyName,
                keyPrefix,
                keyLast4,
                keyHash,
                keyType,
                scenarioCode,
                noExpiryReason,
                status,
                permissionCodes,
                allowedIpCidrs,
                expiresAt,
                lastUsedAt,
                lastUsedIp,
                Objects.requireNonNull(failedAt, "failedAt must not be null"),
                failedAt,
                "LOW",
                summary,
                failureCount + 1,
                resetCount,
                lastResetAt,
                createdBy,
                createdAt,
                failedAt,
                revokedAt,
                revokedBy
        );
    }

    public IamApiKey withResetSecret(String keyPrefix, String keyLast4, String keyHash, Instant resetAt, Instant expiresAt) {
        return new IamApiKey(
                tenantId,
                appId,
                apiKeyId,
                userId,
                keyName,
                keyPrefix,
                keyLast4,
                keyHash,
                keyType,
                scenarioCode,
                noExpiryReason,
                IamApiKeyStatus.ACTIVE,
                permissionCodes,
                allowedIpCidrs,
                keyType == IamApiKeyType.NO_EXPIRY ? null : expiresAt,
                lastUsedAt,
                lastUsedIp,
                lastFailedAt,
                null,
                null,
                null,
                0,
                resetCount + 1,
                Objects.requireNonNull(resetAt, "resetAt must not be null"),
                createdBy,
                createdAt,
                resetAt,
                null,
                null
        );
    }

    public IamApiKey withSettings(
            String keyName,
            Set<String> permissionCodes,
            Set<String> allowedIpCidrs,
            Instant expiresAt,
            Instant updatedAt
    ) {
        return new IamApiKey(
                tenantId,
                appId,
                apiKeyId,
                userId,
                Objects.requireNonNull(keyName, "keyName must not be null"),
                keyPrefix,
                keyLast4,
                keyHash,
                keyType,
                scenarioCode,
                noExpiryReason,
                status,
                permissionCodes,
                allowedIpCidrs,
                keyType == IamApiKeyType.NO_EXPIRY ? null : expiresAt,
                lastUsedAt,
                lastUsedIp,
                lastFailedAt,
                lastRiskAt,
                riskLevel,
                riskSummary,
                failureCount,
                resetCount,
                lastResetAt,
                createdBy,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null"),
                revokedAt,
                revokedBy
        );
    }

    public IamApiKey withStatus(IamApiKeyStatus status, Instant updatedAt, Long operatorUserId) {
        Objects.requireNonNull(status, "status must not be null");
        Instant revokedAt = status == IamApiKeyStatus.REVOKED ? updatedAt : this.revokedAt;
        Long revokedBy = status == IamApiKeyStatus.REVOKED ? operatorUserId : this.revokedBy;
        return new IamApiKey(
                tenantId,
                appId,
                apiKeyId,
                userId,
                keyName,
                keyPrefix,
                keyLast4,
                keyHash,
                keyType,
                scenarioCode,
                noExpiryReason,
                status,
                permissionCodes,
                allowedIpCidrs,
                expiresAt,
                lastUsedAt,
                lastUsedIp,
                lastFailedAt,
                lastRiskAt,
                riskLevel,
                riskSummary,
                failureCount,
                resetCount,
                lastResetAt,
                createdBy,
                createdAt,
                Objects.requireNonNull(updatedAt, "updatedAt must not be null"),
                revokedAt,
                revokedBy
        );
    }

    private static Set<String> immutableOrdered(Set<String> values, String message) {
        LinkedHashSet<String> ordered = new LinkedHashSet<>(Objects.requireNonNull(values, message));
        ordered.removeIf(value -> value == null || value.isBlank());
        return Collections.unmodifiableSet(ordered);
    }

    private static boolean matchesCidr(String cidr, String sourceIp) {
        if (cidr == null || cidr.isBlank()) {
            return false;
        }
        String value = cidr.trim();
        if (!value.contains("/")) {
            return value.equals(sourceIp);
        }
        String[] parts = value.split("/", -1);
        if (parts.length != 2) {
            return false;
        }
        try {
            long network = ipv4ToLong(parts[0]);
            long address = ipv4ToLong(sourceIp);
            int prefixLength = Integer.parseInt(parts[1]);
            if (prefixLength < 0 || prefixLength > 32) {
                return false;
            }
            long mask = prefixLength == 0 ? 0L : (0xffffffffL << (32 - prefixLength)) & 0xffffffffL;
            return (network & mask) == (address & mask);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }

    private static long ipv4ToLong(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("invalid IPv4 address");
        }
        String[] parts = value.trim().split("\\.", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException("invalid IPv4 address");
        }
        long result = 0;
        for (String part : parts) {
            int octet = Integer.parseInt(part);
            if (octet < 0 || octet > 255) {
                throw new IllegalArgumentException("invalid IPv4 address");
            }
            result = (result << 8) | octet;
        }
        return result;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }
}
