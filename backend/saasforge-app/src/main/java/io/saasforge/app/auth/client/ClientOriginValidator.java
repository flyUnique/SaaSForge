package io.saasforge.app.auth.client;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientType;

import java.util.Set;

public class ClientOriginValidator {

    public void validate(IamAppClient client, String origin) {
        if (!isBrowserClient(client.clientType())) {
            return;
        }
        Set<String> allowedOrigins = client.allowedOrigins();
        if (allowedOrigins == null || allowedOrigins.isEmpty()) {
            return;
        }
        if (origin == null || origin.isBlank() || !allowedOrigins.contains(origin.trim())) {
            throw AppClientResolutionException.originDenied();
        }
    }

    public void validateRegisteredBrowserOrigin(IamAppClient client, String origin) {
        if (!isBrowserClient(client.clientType())) throw AppClientResolutionException.typeMismatch();
        if (origin == null || origin.isBlank() || client.allowedOrigins() == null || !client.allowedOrigins().contains(origin.trim())) {
            throw AppClientResolutionException.originDenied();
        }
    }

    private boolean isBrowserClient(IamAppClientType clientType) {
        return clientType == IamAppClientType.ADMIN_WEB
                || clientType == IamAppClientType.PORTAL_WEB
                || clientType == IamAppClientType.BUSINESS_WEB;
    }
}
