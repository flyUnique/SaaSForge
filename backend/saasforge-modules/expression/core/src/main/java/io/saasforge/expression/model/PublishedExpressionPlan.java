package io.saasforge.expression.model;

import io.saasforge.expression.application.ExpressionDigestService;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;

import java.util.Objects;

public record PublishedExpressionPlan(
        ExpressionDefinition definition,
        ExpressionContextSchema contextSchemaSnapshot,
        ExpressionPolicy policySnapshot,
        String engineArtifactVersion,
        String securityProfileVersion,
        String normalizedExpressionDigest,
        String functionRegistryDigest,
        String contextSchemaDigest,
        String policyDigest,
        ExpectedResultType resultType
) {
    public PublishedExpressionPlan {
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(contextSchemaSnapshot, "contextSchemaSnapshot");
        Objects.requireNonNull(policySnapshot, "policySnapshot");
        engineArtifactVersion = requireText(engineArtifactVersion, "engineArtifactVersion");
        securityProfileVersion = requireText(securityProfileVersion, "securityProfileVersion");
        normalizedExpressionDigest = requireText(normalizedExpressionDigest, "normalizedExpressionDigest");
        functionRegistryDigest = requireText(functionRegistryDigest, "functionRegistryDigest");
        contextSchemaDigest = requireText(contextSchemaDigest, "contextSchemaDigest");
        policyDigest = requireText(policyDigest, "policyDigest");
        Objects.requireNonNull(resultType, "resultType");

        ExpressionDigestService digests = new ExpressionDigestService();
        if (!securityProfileVersion.equals(policySnapshot.securityProfileVersion())
                || !normalizedExpressionDigest.equals(digests.normalizedExpressionDigest(definition.source()))
                || !functionRegistryDigest.equals(digests.functionRegistryDigest(policySnapshot.allowedFunctions()))
                || !contextSchemaDigest.equals(digests.contextSchemaDigest(contextSchemaSnapshot))
                || !policyDigest.equals(digests.policyDigest(policySnapshot))) {
            throw new ExpressionException(
                    ExpressionErrorCode.EXPRESSION_PLAN_DIGEST_MISMATCH,
                    "Published expression plan declarations do not match their digests");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value.trim();
    }
}
