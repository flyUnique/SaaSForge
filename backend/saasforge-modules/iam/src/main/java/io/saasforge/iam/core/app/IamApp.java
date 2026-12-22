package io.saasforge.iam.core.app;

public record IamApp(
        Long appId,
        String appCode,
        String appName,
        String status
) {
}
