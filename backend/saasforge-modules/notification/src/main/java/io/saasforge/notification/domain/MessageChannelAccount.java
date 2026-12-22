package io.saasforge.notification.domain;

import java.time.Instant;
import java.util.Objects;

public record MessageChannelAccount(
        Long id,
        Long appId,
        Long tenantId,
        MessageChannel channel,
        String providerCode,
        String accountName,
        String senderName,
        String senderAddress,
        Integer priority,
        MessageChannelAccountStatus status,
        String configPayload,
        String secretRef,
        String credentialCiphertext,
        String credentialKeyVersion,
        Integer dailyQuota,
        Integer monthlyQuota,
        Instant createdAt,
        Instant updatedAt,
        Long versionNo,
        Long httpEndpointProfileId,
        String callbackPath,
        Long createdBy,
        Long updatedBy
) {

    public MessageChannelAccount(Long id, Long appId, Long tenantId, MessageChannel channel, String providerCode,
            String accountName, String senderName, String senderAddress, Integer priority, MessageChannelAccountStatus status,
            String configPayload, String secretRef, String credentialCiphertext, String credentialKeyVersion,
            Integer dailyQuota, Integer monthlyQuota, Instant createdAt, Instant updatedAt, Long versionNo) {
        this(id, appId, tenantId, channel, providerCode, accountName, senderName, senderAddress, priority, status,
                configPayload, secretRef, credentialCiphertext, credentialKeyVersion, dailyQuota, monthlyQuota,
                createdAt, updatedAt, versionNo, null, null, null, null);
    }

    public MessageChannelAccount {
        Objects.requireNonNull(id, "id must not be null");
        requirePositive(appId, "appId must be positive");
        requirePositive(tenantId, "tenantId must be positive");
        Objects.requireNonNull(channel, "channel must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        requireText(providerCode, "providerCode must not be blank");
        requireText(accountName, "accountName must not be blank");
        priority = priority == null ? 0 : priority;
        configPayload = configPayload == null || configPayload.isBlank() ? "{}" : configPayload;
        secretRef = blankToNull(secretRef);
        credentialCiphertext = blankToNull(credentialCiphertext);
        credentialKeyVersion = blankToNull(credentialKeyVersion);
        if ((credentialCiphertext == null) != (credentialKeyVersion == null)) {
            throw new IllegalArgumentException("credential ciphertext and keyVersion must be configured together");
        }
        if (channel == MessageChannel.HTTP_CALLBACK) {
            requirePositive(httpEndpointProfileId, "HTTP Profile required");
            if (callbackPath == null || !callbackPath.startsWith("/") || callbackPath.startsWith("//")
                    || callbackPath.length() > 2048 || callbackPath.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("HTTP callback path invalid");
            }
            if (secretRef != null || credentialCiphertext != null || credentialKeyVersion != null || !"{}".equals(configPayload)) {
                throw new IllegalArgumentException("HTTP credentials belong to the shared Profile");
            }
        } else if (httpEndpointProfileId != null || callbackPath != null) {
            throw new IllegalArgumentException("HTTP target is only valid for HTTP_CALLBACK");
        }
        versionNo = versionNo == null ? 0L : versionNo;
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    private static void requirePositive(Long value, String message) {
        if (value == null || value <= 0) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
