package io.saasforge.expression.model;

public interface CompiledExpression {
    ExpressionProviderCoordinates coordinates();

    String normalizedExpressionDigest();

    int estimatedWeightBytes();
}
