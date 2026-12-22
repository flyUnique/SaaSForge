package io.saasforge.dataexchange.application.release;

import com.fasterxml.jackson.annotation.JsonIgnore;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;

import tools.jackson.databind.annotation.JsonSerialize;
import tools.jackson.databind.ser.std.ToStringSerializer;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Head;
import io.saasforge.dataexchange.application.release.ExchangeInstallationFinalizer.Disposition;
import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;

import java.time.Instant;
import java.util.Objects;

/** An owned short-lived restoration proof; its previous state comes from the actual immutable publication. */
public record ExchangeRestorationPlan(ExchangeCandidateRef ref, String subjectDigest, Disposition disposition,
        Head expectedCurrent, Head restoreTarget, ExchangePublishedSelection previous,
        @JsonSerialize(using = ToStringSerializer.class) Long validatedBy, Instant validatedAt, Instant expiresAt) {
    @JsonIgnore
    public String digest() {
        try {
            var json = new tools.jackson.databind.json.JsonMapper().rebuild().findAndAddModules()
                    .disable(tools.jackson.databind.cfg.DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
            return ExchangeContentDigest.sha256(ExchangeJsonCanonicalizer
                    .canonicalObject(json.writeValueAsString(this), "restorationPlan"));
        } catch (JacksonException failure) {
            throw new IllegalStateException("EXCHANGE_RESTORATION_PLAN_INVALID", failure);
        }
    }
    public ExchangeRestorationPlan {
        Objects.requireNonNull(ref); ExchangeContentDigest.requireLowercaseSha256(subjectDigest, "subjectDigest");
        Objects.requireNonNull(disposition); Objects.requireNonNull(expectedCurrent); Objects.requireNonNull(restoreTarget);
        ExchangeCandidateRef.positive(validatedBy, "validatedBy"); Objects.requireNonNull(validatedAt); Objects.requireNonNull(expiresAt);
        if (!expiresAt.isAfter(validatedAt) || expiresAt.isAfter(validatedAt.plusSeconds(600))
                || disposition == Disposition.PINNED && (!expectedCurrent.equals(restoreTarget) || previous != null)
                || disposition == Disposition.CURRENT && ((restoreTarget.currentPublishedVersionId() == null) != (previous == null)
                    || previous != null && (!ref.owner().equals(previous.owner()) || ref.type() != previous.type()
                        || !ref.resourceId().equals(previous.resourceId()) || !restoreTarget.currentPublishedVersionId().equals(previous.versionId()))))
            throw new IllegalArgumentException("EXCHANGE_RESTORATION_PLAN_INVALID");
    }
}
