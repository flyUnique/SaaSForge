package io.saasforge.expression.model;

import java.util.Objects;

public record ExpressionEvaluationResult(Object value, ExpressionEvaluationReceipt receipt) {
    public ExpressionEvaluationResult {
        Objects.requireNonNull(receipt, "receipt");
    }
}
