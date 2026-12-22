package io.saasforge.esign.domain;

public record EsignResolvedProviderBinding(
        String providerAccountId,
        String providerOrganizationId,
        String providerSealId
) {
}
