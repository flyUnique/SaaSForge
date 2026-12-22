package io.saasforge.workflow.core.condition;

import io.saasforge.expression.model.ExpressionCompileRequest;
import io.saasforge.expression.model.PublishedExpressionPlan;
import io.saasforge.expression.port.ExpressionCompiler;

public enum WorkflowExpressionCompileMode {
    PUBLISH, VALIDATION;

    public PublishedExpressionPlan compile(ExpressionCompiler compiler, ExpressionCompileRequest request) {
        return this == PUBLISH ? compiler.compile(request) : compiler.compileForValidation(request);
    }
}
