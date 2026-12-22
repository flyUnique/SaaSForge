package io.saasforge.iam.application;

import java.time.Instant;
import java.util.Set;

public record UpdateApiKeyCommand(
        Long appId,
        Long tenantId,
        Long apiKeyId,
        Long operatorUserId,
        String keyName,
        Set<String> permissionCodes,
        Set<String> allowedIpCidrs,
        Instant expiresAt
) {
}
