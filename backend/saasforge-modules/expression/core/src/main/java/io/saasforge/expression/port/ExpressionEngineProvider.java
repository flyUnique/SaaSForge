package io.saasforge.expression.port;

import io.saasforge.expression.model.CompiledExpression;
import io.saasforge.expression.model.ExpressionCompilation;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.expression.model.ExpressionProviderDescriptor;
import io.saasforge.expression.model.PublishedExpressionPlan;

public interface ExpressionEngineProvider {
    ExpressionProviderDescriptor descriptor();

    ExpressionCompilation compile(ExpressionCompileRequest request);

    CompiledExpression rehydrate(PublishedExpressionPlan plan);

    ExpressionEvaluationResult evaluate(
            CompiledExpression compiled,
            ExpressionEvaluationRequest request);
}
