package io.saasforge.expression.model;

public record ExpressionDefinition(
        String providerCode,
        String providerContractVersion,
        String dialectVersion,
        String source
) {
}
