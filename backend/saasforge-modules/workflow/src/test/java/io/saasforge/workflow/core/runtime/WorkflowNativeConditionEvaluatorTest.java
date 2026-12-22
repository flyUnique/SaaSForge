package io.saasforge.workflow.core.runtime;

import io.saasforge.expression.model.ExpressionEvaluationReceipt;
import io.saasforge.expression.model.ExpressionEvaluationResult;
import io.saasforge.workflow.adapter.json.WorkflowCompiledWireFixtures;
import io.saasforge.workflow.core.condition.CompiledWorkflowCondition;
import io.saasforge.workflow.core.condition.CompiledWorkflowConditionRule;
import io.saasforge.workflow.core.condition.WorkflowConditionMode;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class WorkflowNativeConditionEvaluatorTest {
    @Test
    void actualPlanResultSelectsTrueOrDefaultPortAndRejectsNoDecision() {
        var evaluator = new WorkflowNativeConditionEvaluator((plan, request) -> new ExpressionEvaluationResult(
                ((Map<?, ?>) request.context().get("input")).get("ok"), receipt()));
        var condition = new CompiledWorkflowCondition.Native(WorkflowConditionMode.EXCLUSIVE, "false", List.of(
                new CompiledWorkflowConditionRule("r", "true", 1, WorkflowCompiledWireFixtures.plan())));
        var template = WorkflowPublishedReleaseFixtures.nativeTemplate(1);
        assertThat(evaluator.evaluate(template, "gate", condition, Map.of("ok", true), "sha256:" + "a".repeat(64)))
                .containsExactly("true");
        assertThat(evaluator.evaluate(template, "gate", condition, Map.of("ok", false), "sha256:" + "a".repeat(64)))
                .containsExactly("false");
        assertThatThrownBy(() -> evaluator.evaluate(template, "gate", condition, Map.of("ok", "true"), "sha256:" + "a".repeat(64)))
                .isInstanceOf(IllegalStateException.class);
        var empty = new CompiledWorkflowCondition.Native(WorkflowConditionMode.EXCLUSIVE, null, List.of());
        assertThatThrownBy(() -> evaluator.evaluate(template, "gate", empty, Map.of(), "sha256:" + "a".repeat(64)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void validationPlansUseDigestIdentityAndTrustedAppWhilePublishedPlansKeepTheirExactIdentity() {
        var condition = new CompiledWorkflowCondition.Native(WorkflowConditionMode.EXCLUSIVE, "false", List.of(
                new CompiledWorkflowConditionRule("r", "true", 1, WorkflowCompiledWireFixtures.plan())));
        String digest = "sha256:" + "a".repeat(64);
        var requests = new java.util.ArrayList<io.saasforge.expression.model.ExpressionEvaluationRequest>();
        var evaluator = new WorkflowNativeConditionEvaluator((plan, request) -> {
            requests.add(request);
            return new ExpressionEvaluationResult(true, receipt());
        });
        for (Long app : List.of(22L, 33L)) {
            var original = WorkflowPublishedReleaseFixtures.nativeTemplate(1);
            var template = new io.saasforge.workflow.core.WorkflowTemplate(original.id(), app, original.tenantId(), original.flowCode(),
                    original.flowName(), original.flowMode(), original.version(), original.status(), original.serviceScope(), original.nodes(),
                    original.templateConfig(), original.graphDefinition(), original.compiledPayload(), original.contentHash(), original.description(), original.publishedAt(), original.audit());
            assertThat(evaluator.evaluateValidation(template, "gate", condition, Map.of(), digest)).containsExactly("true");
            var identity = requests.getLast().identity();
            assertThat(identity.scope()).isEqualTo(io.saasforge.expression.model.ExpressionScopeKey.app(app));
            assertThat(identity.resourceId()).isEqualTo("validation:" + digest);
            assertThat(identity.resourceVersion()).isEqualTo(1);
            evaluator.evaluate(template, "gate", condition, Map.of(), digest);
            assertThat(requests.getLast().identity().resourceId()).isEqualTo(template.id().toString());
            assertThat(requests.getLast().identity().resourceVersion()).isEqualTo(template.version());
        }
    }

    private ExpressionEvaluationReceipt receipt() {
        return new ExpressionEvaluationReceipt("provider", "v1", "v1", "digest", "digest", 0, "SUCCEEDED");
    }
}
