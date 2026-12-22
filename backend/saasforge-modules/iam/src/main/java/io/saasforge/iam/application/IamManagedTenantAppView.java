package io.saasforge.iam.application;

public record IamManagedTenantAppView(
        Long appId,
        String appCode,
        String appName,
        String status
) {
}
