package io.saasforge.expression.aviator;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ExpressionModuleDependencyBoundaryTest {

    @Test
    void expressionArtifactsDoNotSeeWorkflowAgentSandboxOrBusinessTypes() {
        assertThat(classIsMissing("io.saasforge.workflow.core.WorkflowTemplate")).isTrue();
        assertThat(classIsMissing("io.saasforge.agent.application.AgentRunner")).isTrue();
        assertThat(classIsMissing("io.saasforge.sandbox.application.SandboxGateway")).isTrue();
        assertThat(classIsMissing("io.saasforge.biz.order.application.OrderApplicationService")).isTrue();
    }

    private boolean classIsMissing(String name) {
        try {
            Class.forName(name, false, getClass().getClassLoader());
            return false;
        } catch (ClassNotFoundException expected) {
            return true;
        }
    }
}
