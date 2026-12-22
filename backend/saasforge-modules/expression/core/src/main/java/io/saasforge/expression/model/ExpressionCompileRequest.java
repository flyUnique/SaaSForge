package io.saasforge.expression.model;

import io.saasforge.expression.policy.ExpressionPolicy;
import io.saasforge.expression.schema.ExpressionContextSchema;

import java.util.Objects;

public record ExpressionCompileRequest(
        ExpressionPlanIdentity identity,
        ExpressionDefinition definition,
        ExpressionContextSchema contextSchema,
        ExpressionPolicy policy,
        ExpectedResultType expectedResultType
) {
    public ExpressionCompileRequest {
        Objects.requireNonNull(identity, "identity");
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(contextSchema, "contextSchema");
        Objects.requireNonNull(policy, "policy");
        Objects.requireNonNull(expectedResultType, "expectedResultType");
    }
}
