package io.saasforge.app.iam.config;

import io.saasforge.iam.port.IamAppClientRepository;

/** Explicit external directory registration. Coordinates never derive from an environment URL or tenant. */
public final class InternalDingtalkRegistration {
    public static final String CLIENT_CODE = InternalExternalLoginRegistration.CLIENT_CODE;

    private InternalDingtalkRegistration() {
    }

    public static io.saasforge.iam.core.app.IamAppClient registeredClient(IamAppClientRepository repository) {
        return InternalExternalLoginRegistration.registeredClient(repository);
    }
}
