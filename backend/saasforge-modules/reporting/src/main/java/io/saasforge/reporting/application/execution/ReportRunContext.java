package io.saasforge.reporting.application.execution;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Objects;

public record ReportRunContext(
        Instant executionInstant,
        ZoneId zoneId,
        Locale locale,
        Long routeBindingId,
        Long policyRevision
) {
    public ReportRunContext(Instant executionInstant, ZoneId zoneId, Locale locale) {
        this(executionInstant, zoneId, locale, null, null);
    }

    public ReportRunContext { executionInstant = Objects.requireNonNull(executionInstant); zoneId = Objects.requireNonNull(zoneId); locale = Objects.requireNonNull(locale); }
}
