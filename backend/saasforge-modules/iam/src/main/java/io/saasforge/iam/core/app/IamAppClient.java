package io.saasforge.iam.core.app;

import java.util.Set;

public record IamAppClient(
        Long clientId,
        Long appId,
        String appCode,
        String appName,
        String clientCode,
        String clientName,
        IamAppClientType clientType,
        IamAppClientStatus status,
        IamAppClientStatus appStatus,
        Set<String> allowedOrigins,
        String configPayload
) {
}
