package io.saasforge.reporting.application.port;

import io.saasforge.reporting.domain.business.ReportBusinessReference;
import io.saasforge.reporting.application.business.ReportBusinessSnapshotBinding;
import io.saasforge.security.SecurityContext;

import java.util.Optional;

/**
 * Business implementations must load the persisted business object and its snapshot association in the trusted
 * App and tenant, then verify the current principal may read all data exposed by that snapshot. A caller-supplied
 * business ID, same-tenant membership, or a guessed snapshot ID is never sufficient authorization.
 * Return empty for an absent association, unsupported business type, or denied access. Rechecked for every page.
 */
@FunctionalInterface
public interface ReportBusinessSnapshotAccessPort {

    Optional<ReportBusinessSnapshotBinding> authorizeView(SecurityContext context, ReportBusinessReference reference);

    default Optional<ReportBusinessSnapshotBinding> authorizeExport(SecurityContext context, ReportBusinessReference reference) {
        return Optional.empty();
    }

    static ReportBusinessSnapshotAccessPort denyAll() {
        return (context, reference) -> Optional.empty();
    }
}
