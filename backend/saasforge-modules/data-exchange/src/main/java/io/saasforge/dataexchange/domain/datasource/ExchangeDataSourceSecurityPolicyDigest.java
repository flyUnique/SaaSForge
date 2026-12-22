package io.saasforge.dataexchange.domain.datasource;

import io.saasforge.dataexchange.domain.common.ExchangeContentDigest;
import io.saasforge.dataexchange.domain.common.ExchangeJsonCanonicalizer;

import java.util.Objects;

public final class ExchangeDataSourceSecurityPolicyDigest {

    private ExchangeDataSourceSecurityPolicyDigest() {
    }

    public static String calculate(ExchangeDataSourceVersion version) {
        Objects.requireNonNull(version, "version");
        return calculate(version.resourcePolicyJson(), version.tenantIsolationMode());
    }

    public static String calculate(String resourcePolicyJson, TenantIsolationMode tenantIsolationMode) {
        return ExchangeContentDigest.sha256(
                ExchangeJsonCanonicalizer.canonicalObject(resourcePolicyJson, "resourcePolicyJson"),
                Objects.requireNonNull(tenantIsolationMode, "tenantIsolationMode")
        );
    }
}
