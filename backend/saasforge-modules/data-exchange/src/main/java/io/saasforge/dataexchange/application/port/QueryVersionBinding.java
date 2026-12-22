package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import java.time.Instant;
import java.util.Objects;

/** Immutable target configuration association; maintained only by an authenticated SYS_USER. */
public record QueryVersionBinding(Long queryVersionId, Long dataSourceVersionId, Long configRevisionId,
                                  String bindingDigest, Long boundBy, Instant boundAt) {
    public QueryVersionBinding {
        positive(queryVersionId); positive(dataSourceVersionId); positive(configRevisionId); positive(boundBy);
        ExchangeContentDigest.requireLowercaseSha256(bindingDigest, "bindingDigest");
        Objects.requireNonNull(boundAt, "boundAt");
    }
    private static void positive(Long value) {
        if (value == null || value <= 0) throw new IllegalArgumentException("binding identity must be positive");
    }
}
