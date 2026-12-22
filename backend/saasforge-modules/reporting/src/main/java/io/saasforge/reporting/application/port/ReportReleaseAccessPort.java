package io.saasforge.reporting.application.port;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface ReportReleaseAccessPort {

    void requireAllowed(
            SecurityContext context,
            Long installationId,
            String resourceType,
            Long versionId,
            boolean validationOnly
    );

    static ReportReleaseAccessPort denyAll() {
        return (context, installationId, resourceType, versionId, validationOnly) -> {
            throw new IllegalStateException("REPORT_RELEASE_ACCESS_UNAVAILABLE");
        };
    }
}
