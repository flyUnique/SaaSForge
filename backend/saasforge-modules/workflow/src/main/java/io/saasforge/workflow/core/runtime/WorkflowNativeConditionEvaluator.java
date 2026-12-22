package io.saasforge.workflow.core.runtime;

import io.saasforge.expression.model.ExpressionEvaluationRequest;
import io.saasforge.expression.model.ExpressionPlanIdentity;
import io.saasforge.expression.model.ExpressionScopeKey;
import io.saasforge.expression.port.ExpressionEvaluator;
import io.saasforge.workflow.core.WorkflowTemplate;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.CompiledWorkflowConditionRule;
import io.saasforge.workflow.core.condition.WorkflowConditionMode;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Executes only the authenticated, published plans; author source is never compiled at runtime. */
public final class WorkflowNativeConditionEvaluator {
    private final ExpressionEvaluator expressions;

    public WorkflowNativeConditionEvaluator(ExpressionEvaluator expressions) {
        this.expressions = Objects.requireNonNull(expressions, "expressions");
    }

    public static WorkflowNativeConditionEvaluator unavailable() {
        return new WorkflowNativeConditionEvaluator((plan, request) -> { throw WorkflowRuntimeException.nativeConditionRuntimeUnavailable(); });
    }

    public List<String> evaluateValidation(WorkflowTemplate template, String nodeKey, CompiledWorkflowCondition condition,
            Map<String, Object> input, String authoringDigest) {
        io.saasforge.workflow.core.condition.WorkflowConditionCompiler.requireValidationDigest(authoringDigest);
        return evaluate(template, nodeKey, condition, input, authoringDigest, "validation:" + authoringDigest, 1);
    }

    public List<String> evaluate(WorkflowTemplate template, String nodeKey, CompiledWorkflowCondition condition,
                                 Map<String, Object> input, String releaseDigest) {
        return evaluate(template, nodeKey, condition, input, releaseDigest, template.id().toString(), template.version());
    }

    private List<String> evaluate(WorkflowTemplate template, String nodeKey, CompiledWorkflowCondition condition,
            Map<String, Object> input, String releaseDigest, String resourceId, int resourceVersion) {
        if (!(condition instanceof CompiledWorkflowCondition.Native nativePlan)) {
            throw new IllegalStateException("GRAPH requires a native compiled control decision");
        }
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        ExpressionScopeKey scope = template.tenantId() == null ? ExpressionScopeKey.app(template.appId())
                : ExpressionScopeKey.tenant(template.appId(), template.tenantId());
        for (CompiledWorkflowConditionRule rule : nativePlan.rules()) {
            var identity = new ExpressionPlanIdentity(scope, "workflow-template", resourceId,
                    resourceVersion, nodeKey, rule.ruleKey());
            var context = Map.<String, Object>of("input", input,
                    "workflow", Map.of("flowCode", template.flowCode(), "version", template.version(), "nodeKey", nodeKey),
                    "evaluation", Map.of("releaseDigest", releaseDigest, "ruleKey", rule.ruleKey()));
            Object value = expressions.evaluate(rule.plan(), new ExpressionEvaluationRequest(identity, context)).value();
            if (!(value instanceof Boolean decision)) { throw new IllegalStateException("Control expression must return BOOLEAN"); }
            if (decision) {
                selected.add(rule.portKey());
                if (nativePlan.mode() == WorkflowConditionMode.EXCLUSIVE) { break; }
            }
        }
        if (selected.isEmpty() && nativePlan.defaultPort() != null) { selected.add(nativePlan.defaultPort()); }
        if (selected.isEmpty()) { throw new IllegalStateException("Control expression selected no published exit"); }
        return List.copyOf(selected);
    }
}
