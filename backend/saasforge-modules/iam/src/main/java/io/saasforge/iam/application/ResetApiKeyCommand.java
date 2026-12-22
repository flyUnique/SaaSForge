package io.saasforge.iam.application;

import java.time.Instant;

public record ResetApiKeyCommand(
        Long appId,
        Long tenantId,
        Long apiKeyId,
        Long operatorUserId,
        Instant expiresAt
) {
}
