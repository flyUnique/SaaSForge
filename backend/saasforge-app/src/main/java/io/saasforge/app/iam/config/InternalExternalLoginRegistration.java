package io.saasforge.app.iam.config;

import io.saasforge.iam.core.app.IamAppClient;
import io.saasforge.iam.core.app.IamAppClientStatus;
import io.saasforge.iam.core.app.IamAppClientType;
import io.saasforge.iam.port.IamAppClientRepository;

import java.util.Set;

/** Explicit registration shared by browser external identity providers. */
public final class InternalExternalLoginRegistration {
    public static final String CLIENT_CODE = "platform-admin-web";

    private InternalExternalLoginRegistration() {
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
