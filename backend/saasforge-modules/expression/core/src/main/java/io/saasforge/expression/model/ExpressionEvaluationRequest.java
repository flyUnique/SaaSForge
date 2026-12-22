package io.saasforge.expression.model;

import io.saasforge.expression.application.ExpressionContextSanitizer;
import io.saasforge.expression.schema.ExpressionContextSchema;

import java.util.List;
import java.util.Map;
import java.util.Objects;

public record ExpressionEvaluationRequest(
        ExpressionPlanIdentity identity,
        Map<String, Object> context
) {
    public ExpressionEvaluationRequest {
        Objects.requireNonNull(identity, "identity");
        context = new ExpressionContextSanitizer().sanitize(
                Objects.requireNonNull(context, "context"),
                new ExpressionContextSchema("runtime", List.of()));
    }
}
