package io.saasforge.bi.application.port;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface BiReleaseAccessPort {

    void requireAllowed(
            SecurityContext context,
            Long bindingId,
            String resourceType,
            Long versionId,
            boolean validationOnly
    );

    static BiReleaseAccessPort denyAll() {
        return (context, bindingId, resourceType, versionId, validationOnly) -> {
            throw new IllegalStateException("BI_RELEASE_ACCESS_UNAVAILABLE");
        };
    }
}
