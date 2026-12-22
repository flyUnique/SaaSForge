package io.saasforge.iam.core.app;

import java.time.Instant;

public record IamTenantAppGrant(
        Long grantId,
        Long tenantId,
        Long appId,
        String status,
        Instant enabledAt,
        Instant disabledAt,
        Instant createdAt,
        Instant updatedAt,
        long versionNo
) {
}
