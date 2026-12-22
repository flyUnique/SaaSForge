package io.saasforge.dataexchange.application.port;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface ExchangeReleaseAccessPort {

    SqlConnectionBinding requireAllowed(
            SecurityContext context,
            Long bindingId,
            Long versionId,
            boolean validationOnly
    );

    static ExchangeReleaseAccessPort denyAll() {
        return (context, bindingId, versionId, validationOnly) -> {
            throw new IllegalStateException("EXCHANGE_RELEASE_ACCESS_UNAVAILABLE");
        };
    }
}
