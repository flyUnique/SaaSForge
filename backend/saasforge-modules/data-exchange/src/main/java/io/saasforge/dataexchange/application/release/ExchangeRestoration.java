package io.saasforge.dataexchange.application.release;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head;

import java.time.Instant;
import java.util.Objects;

/** Immutable SYS_USER action, distinct from the publication and from the original review. */
public record ExchangeRestoration(ExchangeRestorationPlan plan, Head after, ExchangePublishedSelection restoredSelection,
        @JsonSerialize(using = ToStringSerializer.class) Long restoredBy, Instant restoredAt) {
    public ExchangeRestoration {
        Objects.requireNonNull(plan); Objects.requireNonNull(after);
        ExchangeCandidateRef.positive(restoredBy, "restoredBy"); Objects.requireNonNull(restoredAt);
        if (!Objects.equals(after.currentPublishedVersionId(), plan.restoreTarget().currentPublishedVersionId())
                || after.enabled() != plan.restoreTarget().enabled()
                || !after.openVersionsDigest().equals(plan.expectedCurrent().openVersionsDigest())
                || (plan.previous() == null) != (restoredSelection == null))
            throw new IllegalArgumentException("EXCHANGE_RESTORATION_FACT_INVALID");
    }
}
