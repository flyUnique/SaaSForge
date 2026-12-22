package io.saasforge.iam.application;

import io.saasforge.iam.core.apikey.IamApiKeyType;

import java.time.Instant;
import java.util.Set;

public record CreateApiKeyCommand(
        Long appId,
        Long tenantId,
        Long userId,
        String keyName,
        IamApiKeyType keyType,
        String scenarioCode,
        String noExpiryReason,
        Set<String> permissionCodes,
        Set<String> allowedIpCidrs,
        Instant expiresAt,
        Long createdBy
) {
}
