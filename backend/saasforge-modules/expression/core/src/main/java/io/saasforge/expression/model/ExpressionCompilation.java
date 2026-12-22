package io.saasforge.expression.model;

import io.saasforge.expression.error.ExpressionDiagnostic;

import java.util.List;
import java.util.Objects;

public record ExpressionCompilation(
        PublishedExpressionPlan publishedPlan,
        CompiledExpression compiledExpression,
        List<ExpressionDiagnostic> diagnostics
) {
    public ExpressionCompilation {
        Objects.requireNonNull(publishedPlan, "publishedPlan");
        Objects.requireNonNull(compiledExpression, "compiledExpression");
        diagnostics = List.copyOf(Objects.requireNonNull(diagnostics, "diagnostics"));
    }
}
