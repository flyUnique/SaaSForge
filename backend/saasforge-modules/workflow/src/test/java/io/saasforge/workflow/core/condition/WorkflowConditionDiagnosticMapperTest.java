package io.saasforge.workflow.core.condition;

import io.saasforge.expression.error.ExpressionDiagnostic;
import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowConditionDiagnosticMapperTest {
    private final WorkflowConditionDiagnosticMapper mapper = new WorkflowConditionDiagnosticMapper();

    @Test
    void mapsEveryExpressionCodeExplicitlyAndClearsGeneratedBuilderCoordinates() {
        WorkflowConditionRule builder = new WorkflowConditionRule("actual", "port", 0, 2,
                WorkflowConditionAuthoringMode.BUILDER, "P", "C", "D", null, Map.of());
        for (ExpressionErrorCode code : ExpressionErrorCode.values()) {
            ExpressionException failure = new ExpressionException(code, "SECRET expression", List.of(
                    new ExpressionDiagnostic("forged", "/source", 5, 6, code)), false, new RuntimeException("SECRET cause"));
            WorkflowConditionProblem problem = mapper.compilationFailure(failure, builder).getFirst();
            assertThat(problem.code().wireCode()).isEqualTo("WORKFLOW_" + code.name());
            assertThat(problem.field()).isEqualTo(WorkflowConditionProblem.Field.BUILDER_DEFINITION);
            assertThat(problem.ruleKey()).isEqualTo("actual");
            assertThat(problem.relativePointer()).isEqualTo("/rules/2/builderDefinition");
            assertThat(problem.line()).isNull();
            assertThat(problem.column()).isNull();
            assertThat(problem.code().safeMessage()).doesNotContain("SECRET", "forged");
        }
    }

    @Test
    void ignoresUnknownExceptionAccessorsAndUsesNullCoordinatesWhenNoEligibleSourceLocationExists() {
        WorkflowConditionRule rule = new WorkflowConditionRule("actual", "port", 0, 0,
                WorkflowConditionAuthoringMode.EXPRESSION, "P", "C", "D", "source", Map.of());
        RuntimeException hostile = new RuntimeException() {
            @Override public String getMessage() { throw new AssertionError("must not inspect message"); }
            @Override public synchronized Throwable getCause() { throw new AssertionError("must not inspect cause"); }
            @Override public String toString() { throw new AssertionError("must not inspect toString"); }
        };
        assertThat(mapper.compilationFailure(hostile, rule).getFirst().code()).isEqualTo(WorkflowConditionProblem.Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR);
        assertThat(mapper.descriptorFailure(hostile, rule).code()).isEqualTo(WorkflowConditionProblem.Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR);
        var failure = new ExpressionException(ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID, "SECRET", List.of(
                new ExpressionDiagnostic("SECRET", "/private", 2, 3, ExpressionErrorCode.EXPRESSION_SYNTAX_INVALID)), false, hostile);
        var problem = mapper.compilationFailure(failure, rule).getFirst();
        assertThat(problem.line()).isNull();
        assertThat(problem.relativePointer()).isEqualTo("/rules/0/expression/source");
    }
}
