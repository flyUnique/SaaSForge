package io.saasforge.bi.application.port;

import io.saasforge.security.SecurityContext;

@FunctionalInterface
public interface BiShareIssuerContextPort {
    /** Current authority only; this context must never execute the shared query. */
    SecurityContext reload(Long appId, String appCode, Long tenantId, Long issuerId);
}
