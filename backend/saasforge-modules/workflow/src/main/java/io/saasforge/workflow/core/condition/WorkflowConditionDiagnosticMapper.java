package io.saasforge.workflow.core.condition;

import io.saasforge.expression.error.ExpressionErrorCode;
import io.saasforge.expression.error.ExpressionException;
import java.util.Comparator;
import java.util.List;

import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Code;
import static io.saasforge.workflow.core.condition.WorkflowConditionProblem.Field;

/** The sole boundary that reads external expression errors; never reads external messages or paths into output. */
public final class WorkflowConditionDiagnosticMapper {
    public WorkflowConditionProblem descriptorFailure(RuntimeException failure, WorkflowConditionRule rule) {
        Code code = failure instanceof ExpressionException expression
                && expression.code() == ExpressionErrorCode.EXPRESSION_PROVIDER_UNAVAILABLE
                ? Code.WORKFLOW_EXPRESSION_PROVIDER_UNAVAILABLE : Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR;
        return new WorkflowConditionProblem(code, Field.PROVIDER, rule.ruleKey(),
                "/rules/" + rule.authorIndex() + "/expression", null, null);
    }

    public List<WorkflowConditionProblem> compilationFailure(RuntimeException failure, WorkflowConditionRule rule) {
        Code code = failure instanceof ExpressionException expression ? mapped(expression.code()) : Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR;
        boolean builder = rule.authoringMode() == WorkflowConditionAuthoringMode.BUILDER;
        Field field = builder ? Field.BUILDER_DEFINITION : Field.SOURCE;
        String pointer = "/rules/" + rule.authorIndex() + (builder ? "/builderDefinition" : "/expression/source");
        if (!builder && failure instanceof ExpressionException expression) {
            List<WorkflowConditionProblem> located = expression.diagnostics().stream()
                    .filter(diagnostic -> diagnostic.code() == expression.code() && diagnostic.path().equals("/source")
                            && diagnostic.line() > 0 && diagnostic.column() > 0)
                    .map(diagnostic -> new WorkflowConditionProblem(code, field, rule.ruleKey(), pointer, diagnostic.line(), diagnostic.column()))
                    .distinct().sorted(Comparator.comparing(WorkflowConditionProblem::line).thenComparing(WorkflowConditionProblem::column)).toList();
            if (!located.isEmpty()) { return located; }
        }
        return List.of(new WorkflowConditionProblem(code, field, rule.ruleKey(), pointer, null, null));
    }

    private Code mapped(ExpressionErrorCode code) {
        return switch (code) {
            case EXPRESSION_PROVIDER_UNAVAILABLE -> Code.WORKFLOW_EXPRESSION_PROVIDER_UNAVAILABLE;
            case EXPRESSION_SCHEMA_UNSUPPORTED -> Code.WORKFLOW_EXPRESSION_SCHEMA_UNSUPPORTED;
            case EXPRESSION_SYNTAX_INVALID -> Code.WORKFLOW_EXPRESSION_SYNTAX_INVALID;
            case EXPRESSION_OPERATOR_UNSUPPORTED -> Code.WORKFLOW_EXPRESSION_OPERATOR_UNSUPPORTED;
            case EXPRESSION_REFERENCE_INVALID -> Code.WORKFLOW_EXPRESSION_REFERENCE_INVALID;
            case EXPRESSION_FUNCTION_FORBIDDEN -> Code.WORKFLOW_EXPRESSION_FUNCTION_FORBIDDEN;
            case EXPRESSION_TYPE_MISMATCH -> Code.WORKFLOW_EXPRESSION_TYPE_MISMATCH;
            case EXPRESSION_COMPLEXITY_EXCEEDED -> Code.WORKFLOW_EXPRESSION_COMPLEXITY_EXCEEDED;
            case EXPRESSION_POLICY_REJECTED -> Code.WORKFLOW_EXPRESSION_POLICY_REJECTED;
            case EXPRESSION_CONTEXT_INVALID -> Code.WORKFLOW_EXPRESSION_CONTEXT_INVALID;
            case EXPRESSION_INPUT_LIMIT_EXCEEDED -> Code.WORKFLOW_EXPRESSION_INPUT_LIMIT_EXCEEDED;
            case EXPRESSION_EVALUATION_LIMIT_EXCEEDED -> Code.WORKFLOW_EXPRESSION_EVALUATION_LIMIT_EXCEEDED;
            case EXPRESSION_EVALUATION_TIMEOUT -> Code.WORKFLOW_EXPRESSION_EVALUATION_TIMEOUT;
            case EXPRESSION_RESULT_INVALID -> Code.WORKFLOW_EXPRESSION_RESULT_INVALID;
            case EXPRESSION_PLAN_DIGEST_MISMATCH -> Code.WORKFLOW_EXPRESSION_PLAN_DIGEST_MISMATCH;
            case EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED -> Code.WORKFLOW_EXPRESSION_VALIDATION_COMPILE_UNSUPPORTED;
            case EXPRESSION_INTERNAL_ERROR -> Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR;
            default -> Code.WORKFLOW_EXPRESSION_INTERNAL_ERROR;
        };
    }
}
