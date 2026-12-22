package io.saasforge.app.agent.config;

import io.saasforge.app.agent.tool.AgentCreateFollowUpTodoToolHandler;
import io.saasforge.app.agent.tool.AgentOpenTodoListToolHandler;
import io.saasforge.todo.application.TodoCreateRule;
import io.saasforge.todo.application.TodoApplicationService;
import io.saasforge.todo.application.TodoRuleProvider;
import io.saasforge.todo.autoconfigure.TodoRuntimeAutoConfiguration;
import io.saasforge.todo.domain.TodoPriority;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;

import java.util.Collection;
import java.util.List;

@AutoConfiguration(after = TodoRuntimeAutoConfiguration.class, before = {
        io.saasforge.agent.autoconfigure.AgentLocalCapabilityDeploymentAutoConfiguration.class,
        io.saasforge.agent.autoconfigure.AgentCapabilityPublicationAutoConfiguration.class})
@ConditionalOnBean(TodoApplicationService.class)
public class AgentTodoToolAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.agent", name = "local-tools-deployment-manifest")
    public AgentOpenTodoListToolHandler agentOpenTodoListToolHandler(TodoApplicationService todos,
            @org.springframework.beans.factory.annotation.Value("${saasforge.agent.local-tools-deployment-manifest}") String deploymentManifestDigest) {
        return new AgentOpenTodoListToolHandler(todos, deploymentManifestDigest);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "saasforge.agent", name = "local-tools-deployment-manifest")
    public AgentCreateFollowUpTodoToolHandler agentCreateFollowUpTodoToolHandler(TodoApplicationService todos,
            @org.springframework.beans.factory.annotation.Value("${saasforge.agent.local-tools-deployment-manifest}") String deploymentManifestDigest) {
        return new AgentCreateFollowUpTodoToolHandler(todos, deploymentManifestDigest);
    }

    @Bean
    @ConditionalOnMissingBean(name = "agentFollowUpTodoRuleProvider")
    public TodoRuleProvider agentFollowUpTodoRuleProvider() {
        TodoCreateRule rule = TodoCreateRule.forUser(
                AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_RULE_CODE,
                AgentCreateFollowUpTodoToolHandler.FOLLOW_UP_EVENT_TYPE,
                "{{title}}",
                "{{summary}}",
                TodoPriority.NORMAL,
                variables -> Long.valueOf(variables.get("assigneeUserId")),
                AgentCreateFollowUpTodoToolHandler.BIZ_TYPE,
                variables -> variables.get("bizId")
        );
        return new TodoRuleProvider() {
            @Override
            public boolean platformWide() {
                return true;
            }

            @Override
            public Long appId() {
                throw new IllegalStateException("agent follow-up todo rules apply to the executing app");
            }

            @Override
            public Collection<TodoCreateRule> createRules() {
                return List.of(rule);
            }
        };
    }
}
