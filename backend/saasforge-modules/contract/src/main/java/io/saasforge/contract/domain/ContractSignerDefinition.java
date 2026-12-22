package io.saasforge.contract.domain;

import io.saasforge.esign.domain.EsignSignerType;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

public record ContractSignerDefinition(
        String signerKey,
        Set<EsignSignerType> allowedSignerTypes,
        String signerRole,
        String source,
        int signOrder,
        boolean required
) {
    private static final Set<String> ALLOWED_SOURCES = Set.of("OUR_SIDE", "BUSINESS_PARTY");

    public ContractSignerDefinition {
        signerKey = ContractSigningDomainSupport.requireText(signerKey, "signerKey");
        allowedSignerTypes = Set.copyOf(new LinkedHashSet<>(Objects.requireNonNull(
                allowedSignerTypes,
                "allowedSignerTypes must not be null"
        )));
        if (allowedSignerTypes.isEmpty()) {
            throw new IllegalArgumentException("allowedSignerTypes must not be empty");
        }
        signerRole = ContractSigningDomainSupport.requireText(signerRole, "signerRole");
        source = ContractSigningDomainSupport.requireText(source, "source").toUpperCase(java.util.Locale.ROOT);
        if (!ALLOWED_SOURCES.contains(source)) {
            throw new IllegalArgumentException("source must be OUR_SIDE or BUSINESS_PARTY");
        }
        if (signOrder <= 0) {
            throw new IllegalArgumentException("signOrder must be positive");
        }
    }
}
