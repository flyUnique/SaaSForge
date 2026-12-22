package io.saasforge.app.agent.config;

import io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler;
import io.saasforge.app.agent.tool.AgentOpenTodoListToolHandler;
import io.saasforge.todo.application.RegisteredTodoRuleRegistry;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoRuleProvider;
import io.saasforge.todo.application.TodoRuleRegistry;
import io.saasforge.todo.domain.TodoAssigneeType;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentTodoToolAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentTodoToolAutoConfiguration.class))
            .withBean(TodoApplicationService.class, () -> mock(TodoApplicationService.class))
            .withPropertyValues("saasforge.agent.local-tools-deployment-manifest=" + "f".repeat(64));

    @Test
    void registersTodoToolHandlerWhenAgentRuntimeIsEnabled() {
        contextRunner

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .hasSingleBean(AgentOpenTodoListToolHandler.class)
                        .hasSingleBean(AgentCreateFollowUpTodoToolHandler.class));
    }

    @Test
    void registersFollowUpTodoRuleProvider() {
        contextRunner

                .run(context -> {
                    assertThat(context).hasNotFailed();
                    TodoRuleProvider provider = context.getBean(TodoRuleProvider.class);
                    TodoRuleRegistry registry = new RegisteredTodoRuleRegistry(List.of(provider));
                    assertThat(provider.platformWide()).isTrue();
                    assertThat(registry.findCreateRule(
                            2L,
                            AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE
                    )).hasValueSatisfying(rule -> {
                        assertThat(rule.ruleCode())
                                .isEqualTo(AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE);
                        assertThat(rule.assigneeType()).isEqualTo(TodoAssigneeType.USER);
                        assertThat(rule.bizType()).isEqualTo(AgentCreateFollowUpTodoToolHandler.BIZ_TYPE);
                        assertThat(rule.assigneeIdResolver().apply(Map.of("assigneeUserId", "501")))
                                .isEqualTo(501L);
                        assertThat(rule.bizIdResolver().apply(Map.of("bizId", "customer-42")))
                                .isEqualTo("customer-42");
                    });
                    assertThat(provider.createRules()).hasSize(1);
                });
    }

    @Test
    void undeclaredDeploymentDoesNotAdvertiseInstallableHandlers() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentTodoToolAutoConfiguration.class))
                .withBean(TodoApplicationService.class, () -> mock(TodoApplicationService.class))

                .run(context -> assertThat(context).hasNotFailed()
                        .doesNotHaveBean(AgentOpenTodoListToolHandler.class)
                        .doesNotHaveBean(AgentCreateFollowUpTodoToolHandler.class));
    }

    @Test
    void invalidDeclaredManifestFailsAssembly() {
        contextRunner.withPropertyValues("saasforge.agent.local-tools-deployment-manifest=invalid")
                .run(context -> assertThat(context).hasFailed());
    }



    @Test
    void backsOffWhenTodoServiceIsMissing() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(AgentTodoToolAutoConfiguration.class))

                .run(context -> assertThat(context)
                        .hasNotFailed()
                        .doesNotHaveBean(AgentOpenTodoListToolHandler.class)
                        .doesNotHaveBean(AgentCreateFollowUpTodoToolHandler.class));
    }
}
