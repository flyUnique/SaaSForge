package io.saasforge.expression.port;

import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.PublishedExpressionPlan;

public interface ExpressionEvaluator {
    ExpressionEvaluationResult evaluate(
            PublishedExpressionPlan plan,
            ExpressionEvaluationRequest request);
}
