package io.saasforge.dataexchange.application.port;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.security.SecurityContext;
import java.util.Objects;

/** Internal only: the calling application service supplies the current trusted execution context. */
public record SqlConnectionBinding(SecurityContext context, Long configRevisionId, String bindingDigest) {
    public SqlConnectionBinding {
        Objects.requireNonNull(context, "context");
        if (context.appId() == null || context.appId() <= 0 || context.tenantId() == null
                || context.tenantId() <= 0 || configRevisionId == null || configRevisionId <= 0) {
            throw new IllegalArgumentException("invalid connection binding context");
        }
        ExchangeContentDigest.requireLowercaseSha256(bindingDigest, "bindingDigest");
    }
    @Override public String toString() { return "SqlConnectionBinding[configRevisionId=" + configRevisionId + "]"; }
}
