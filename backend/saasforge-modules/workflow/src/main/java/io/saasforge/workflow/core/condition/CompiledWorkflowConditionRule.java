package io.saasforge.workflow.core.condition;

import io.saasforge.expression.model.ExpectedResultType;
import io.saasforge.expression.model.PublishedExpressionPlan;
import java.util.Objects;

public record CompiledWorkflowConditionRule(String ruleKey, String portKey, int priority, PublishedExpressionPlan plan) {
    public CompiledWorkflowConditionRule {
        WorkflowConditionValues.key(ruleKey);
        WorkflowConditionValues.key(portKey);
        Objects.requireNonNull(plan, "plan");
        if (plan.resultType() != ExpectedResultType.BOOLEAN) {
            throw new IllegalArgumentException("Condition plan must return BOOLEAN");
        }
    }
}
