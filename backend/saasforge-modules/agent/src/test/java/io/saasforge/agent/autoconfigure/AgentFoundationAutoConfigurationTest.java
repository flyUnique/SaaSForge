package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.security.AgentManagementAccess;
import tools.jackson.databind.json.JsonMapper;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.asynctask.port.AsyncJobHandler;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.Arrays;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

class AgentFoundationAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentFoundationAutoConfiguration.class));

    @Test
    void defaultModeRegistersConsoleQueryFoundationBeans() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(PlatformHardPolicy.class);
            assertThat(context).hasSingleBean(AgentManagementAccess.class);
            assertThat(context).hasSingleBean(Clock.class);
            assertThat(context).hasBean("agentIdSupplier");
            assertThat(context.getBean("agentIdSupplier")).isInstanceOf(Supplier.class);
            assertThat(context).hasBean("agentObjectMapper");
            assertThat(context.getBean("agentObjectMapper")).isInstanceOf(JsonMapper.class);
            assertThat(context).doesNotHaveBean(AsyncJobHandler.class);
            assertNoExecutionBeans(context.getBeanDefinitionNames());
        });
    }

    @Test
    void enabledValidModeRegistersBoundedFoundationBeansOnly() {
        runner
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PlatformHardPolicy.class);
                    assertThat(context).hasSingleBean(Clock.class);
                    assertThat(context).hasBean("agentIdSupplier");
                    assertThat(context.getBean("agentIdSupplier")).isInstanceOf(Supplier.class);
                    assertThat(context).hasBean("agentObjectMapper");
                    assertThat(context.getBean("agentObjectMapper")).isInstanceOf(JsonMapper.class);
                    assertThat(context).doesNotHaveBean(AsyncJobHandler.class);
                    assertNoExecutionBeans(context.getBeanDefinitionNames());
                });
    }

    @Test
    void invalidEnabledModeFailsClosed() {
        runner.withPropertyValues(
                        "saasforge.agent.max-event-page-size=501"
                )
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseMessage(
                            "agent maxEventPageSize must be between 1 and 500");
                });
    }

    private static void assertNoExecutionBeans(String[] beanDefinitionNames) {
        assertThat(Arrays.asList(beanDefinitionNames))
                .noneMatch(name -> name.toLowerCase().contains("runner"))
                .noneMatch(name -> name.toLowerCase().contains("worker"))
                .noneMatch(name -> name.toLowerCase().contains("handler"))
                .noneMatch(name -> name.toLowerCase().contains("controller"))
                .noneMatch(name -> name.toLowerCase().contains("toolexecutor"));
    }
}
