package io.saasforge.bi.application.export;

import io.saasforge.bi.application.common.BiRuntimeException;
import io.saasforge.bi.application.dashboard.BiDashboardDefinitionView;
import io.saasforge.bi.application.dashboard.PublishedDashboardQueryService;
import io.saasforge.bi.domain.version.BiContractSupport;
import io.saasforge.bi.domain.version.BiResourceType;
import io.saasforge.security.SecurityContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

public final class BiPngAuthorizationService {

    private final PublishedDashboardQueryService dashboardQueryService;
    private final Clock clock;
    private final Supplier<String> authorizationIdSupplier;
    private final Duration validity;

    public BiPngAuthorizationService(
            PublishedDashboardQueryService dashboardQueryService,
            Clock clock,
            Supplier<String> authorizationIdSupplier,
            Duration validity
    ) {
        this.dashboardQueryService = Objects.requireNonNull(
                dashboardQueryService, "dashboardQueryService");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.authorizationIdSupplier = Objects.requireNonNull(
                authorizationIdSupplier, "authorizationIdSupplier");
        this.validity = Objects.requireNonNull(validity, "validity");
    }

    public BiPngAuthorizationService(
            PublishedDashboardQueryService dashboardQueryService,
            Clock clock,
            Duration validity
    ) {
        this(dashboardQueryService, clock,
                () -> UUID.randomUUID().toString(), validity);
    }

    public Authorization authorize(
            SecurityContext context,
            String dashboardCode,
            int expectedRevision
    ) {
        BiCsvExportService.requireExportPermission(context);
        if (expectedRevision <= 0) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_REVISION_INVALID", "Dashboard revision is invalid");
        }
        BiDashboardDefinitionView definition = dashboardQueryService.getPublished(
                context, dashboardCode);
        if (definition.revisionNo() != expectedRevision) {
            throw new BiRuntimeException(
                    "BI_DASHBOARD_REVISION_CHANGED", "Dashboard revision changed");
        }
        Instant now = clock.instant();
        return new Authorization(authorizationIdSupplier.get(), now.plus(validity));
    }

    public record Authorization(String authorizationId, Instant expiresAt) {

        public Authorization {
            BiContractSupport.requireText(authorizationId, "authorizationId");
            BiContractSupport.requireInstant(expiresAt, "expiresAt");
        }
    }
}
