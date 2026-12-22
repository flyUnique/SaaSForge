package io.saasforge.expression.port;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;

public interface ExpressionCompiler {
    PublishedExpressionPlan compile(ExpressionCompileRequest request);

    PublishedExpressionPlan compileForValidation(ExpressionCompileRequest request);
}
