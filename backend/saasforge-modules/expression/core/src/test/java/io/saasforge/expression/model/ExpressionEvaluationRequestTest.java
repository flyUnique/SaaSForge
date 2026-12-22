package io.saasforge.expression.model;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ExpressionEvaluationRequestTest {

    @Test
    void preservesNullJsonContextValuesForProviderEvaluation() {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("input", null);

        ExpressionEvaluationRequest request = new ExpressionEvaluationRequest(
                new ExpressionPlanIdentity(ExpressionScopeKey.global(), "template", "t-1", 1L,
                        "component-a", "expression-a"),
                context);

        assertThat(request.context()).containsEntry("input", null);
    }

    @Test
    @SuppressWarnings("unchecked")
    void deepCopiesOnlyJsonSafeValuesAtThePublicProviderBoundary() {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("countries", new java.util.ArrayList<>(List.of("HK")));
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("input", input);

        ExpressionEvaluationRequest request = new ExpressionEvaluationRequest(identity(), context);
        ((List<String>) input.get("countries")).add("SG");

        assertThat(request.context()).containsEntry("input", Map.of("countries", List.of("HK")));
        assertThatThrownBy(() -> new ExpressionEvaluationRequest(identity(), Map.of("input", new Object())))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void mapsMalformedCanonicalStringInputToTheStableContextError() {
        assertThatThrownBy(() -> new ExpressionEvaluationRequest(identity(), Map.of("input", "\uD800")))
                .isInstanceOf(ExpressionException.class)
                .extracting(exception -> ((ExpressionException) exception).code())
                .isEqualTo(ExpressionErrorCode.EXPRESSION_CONTEXT_INVALID);
    }

    private static ExpressionPlanIdentity identity() {
        return new ExpressionPlanIdentity(ExpressionScopeKey.global(), "template", "t-1", 1L,
                "component-a", "expression-a");
    }
}
