package io.saasforge.app.agent.web;

import io.saasforge.app.web.security.RequireTenantType;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AgentAdminTenantOnlyTest {

    @Test
    void allAgentWebControllersRequireAdminTenant() {
        List.of(
                AgentApprovalController.class,
                AgentCapabilityController.class,
                AgentDefinitionController.class,
                AgentMcpConnectionController.class,
                AgentModelProfileController.class,
                AgentPolicyController.class,
                AgentRunController.class,
                AgentRunEventStreamController.class,
                AgentSkillController.class,
                AgentThreadController.class,
                AgentUsageController.class
        ).forEach(controllerType -> {
            RequireTenantType requirement = AnnotatedElementUtils.findMergedAnnotation(
                    controllerType,
                    RequireTenantType.class
            );
            assertThat(requirement)
                    .as("%s tenant type restriction", controllerType.getSimpleName())
                    .isNotNull();
            assertThat(requirement.value()).containsExactly("ADMIN");
            assertThat(requirement.errorCode()).isEqualTo("AGENT_ADMIN_TENANT_REQUIRED");
        });
    }
}
