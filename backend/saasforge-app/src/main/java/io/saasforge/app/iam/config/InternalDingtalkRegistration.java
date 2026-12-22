package io.saasforge.app.iam.config;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.core.directory.DirectorySourceKey;
import io.saasforge.iam.port.IamAppClientRepository;

import java.util.Set;

/** Explicit external directory registration. Coordinates never derive from an environment URL or tenant. */
public final class InternalDingtalkRegistration {
    public static final String CLIENT_CODE = "platform-admin-web";

    private InternalDingtalkRegistration() {
    }

    public static IamAppClient registeredClient(IamAppClientRepository repository) {
        var client = repository.findByClientCode(CLIENT_CODE)
                .orElseThrow(() -> new IllegalArgumentException("Registered SYS_USER Web client required"));
        if (client.status() != IamAppClientStatus.ACTIVE || client.appStatus() != IamAppClientStatus.ACTIVE
                || !Set.of(IamAppClientType.ADMIN_WEB, IamAppClientType.BUSINESS_WEB).contains(client.clientType())) {
            throw new IllegalArgumentException("Active registered SYS_USER Web client required");
        }
        return client;
    }
}
