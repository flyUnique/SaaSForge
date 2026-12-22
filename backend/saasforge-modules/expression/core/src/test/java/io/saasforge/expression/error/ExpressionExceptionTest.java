package io.saasforge.expression.error;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExpressionExceptionTest {

    @Test
    void exposesOnlyStableSafeErrorData() {
        ExpressionException exception = ExpressionException.safe(
                ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID,
                "Expression syntax is invalid",
                List.of(new ExpressionDiagnostic("rule-a", "/condition/rules/0", 1, 4,
                        ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID)));

        assertThat(exception.getMessage()).isEqualTo("Expression syntax is invalid");
        assertThat(exception.toString())
                .doesNotContain("com.googlecode.aviator")
                .doesNotContain("customer-value")
                .doesNotContain("source=");
    }
}
