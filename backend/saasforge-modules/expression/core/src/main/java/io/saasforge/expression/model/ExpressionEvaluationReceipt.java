package io.saasforge.expression.model;

public record ExpressionEvaluationReceipt(
        String providerCode,
        String dialectVersion,
        String securityProfileVersion,
        String normalizedExpressionDigest,
        String policyDigest,
        long durationMs,
        String outcome
) {
}
