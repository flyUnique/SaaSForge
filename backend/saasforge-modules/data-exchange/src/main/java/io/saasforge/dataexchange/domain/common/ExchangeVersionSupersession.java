package io.saasforge.dataexchange.domain.common;

import java.time.Instant;
import java.util.Objects;

/** The application resolves this qualification from an immutable native publication, never client input. */
public record ExchangeVersionSupersession(Long resourceId, Long previousVersionId, Long replacementVersionId, Instant replacedAt) {
    public ExchangeVersionSupersession {
        if (resourceId == null || resourceId <= 0 || previousVersionId == null || previousVersionId <= 0
                || replacementVersionId == null || replacementVersionId <= 0 || previousVersionId.equals(replacementVersionId))
            throw new IllegalArgumentException("EXCHANGE_SUPERSESSION_IDENTITY_INVALID");
        Objects.requireNonNull(replacedAt);
    }
}
