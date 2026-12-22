package io.saasforge.expression.model;

import java.util.Objects;

public record ExpressionPlanCacheKey(
        ExpressionPlanIdentity identity,
        String providerCode,
        String providerContractVersion,
        String dialectVersion,
        String securityProfileVersion,
        String engineArtifactVersion,
        String functionRegistryDigest,
        String contextSchemaDigest,
        String policyDigest,
        String normalizedExpressionDigest
) {
    public ExpressionPlanCacheKey {
        Objects.requireNonNull(identity, "identity");
        providerCode = requireText(providerCode, "providerCode");
        providerContractVersion = requireText(providerContractVersion, "providerContractVersion");
        dialectVersion = requireText(dialectVersion, "dialectVersion");
        securityProfileVersion = requireText(securityProfileVersion, "securityProfileVersion");
        engineArtifactVersion = requireText(engineArtifactVersion, "engineArtifactVersion");
        functionRegistryDigest = requireText(functionRegistryDigest, "functionRegistryDigest");
        contextSchemaDigest = requireText(contextSchemaDigest, "contextSchemaDigest");
        policyDigest = requireText(policyDigest, "policyDigest");
        normalizedExpressionDigest = requireText(normalizedExpressionDigest, "normalizedExpressionDigest");
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }
}
