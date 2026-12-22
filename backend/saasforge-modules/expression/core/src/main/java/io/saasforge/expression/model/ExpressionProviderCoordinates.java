package io.saasforge.expression.model;

public record ExpressionProviderCoordinates(
        String providerCode,
        String providerContractVersion,
        String dialectVersion
) {
}
