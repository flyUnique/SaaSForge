package io.saasforge.app.agent.config;

import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpCredentialResolver;
import io.saasforge.app.agent.mcp.StreamableHttpAgentMcpClient;
import io.saasforge.app.agent.mcp.UnauthenticatedAgentMcpCredentials;
import io.saasforge.app.credential.mcp.AgentMcpCredentialCutover;
import io.saasforge.app.credential.schema.CredentialAdoptionReadiness;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AgentMcpRuntimeAutoConfigurationTest {
    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentMcpRuntimeAutoConfiguration.class))
            .withBean(ObjectMapper.class, ObjectMapper::new);

    @Test
    void registersStreamableHttpWithExplicitCredentialResolverAndNetworkPolicy() {
        contextRunner.withBean(AgentMcpCredentialResolver.class, UnauthenticatedAgentMcpCredentials::new)
                .withPropertyValues("saasforge.agent.mcp-client.private-network-origins[0]=https://mcp.example.com:443")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(StreamableHttpAgentMcpClient.class)
                            .hasSingleBean(AgentMcpClient.class);
                    assertThat(context.getBean(AgentMcpClientProperties.class).privateNetworkOrigins())
                            .containsExactly("https://mcp.example.com:443");
                });
    }

    @Test
    void startupGateRejectsLegacyRuntimeGrants() {
        var readiness = new CredentialAdoptionReadiness(mock(javax.sql.DataSource.class));
        new ApplicationContextRunner().withPropertyValues(
                "saasforge.agent.mcp-client.credential-grants[0].reference=secret://test",
                "saasforge.agent.mcp-client.credential-grants[0].app-id=22")
                .run(context -> assertThatThrownBy(() -> AgentMcpCredentialCutover.requireReady(readiness, mock(org.springframework.jdbc.core.JdbcTemplate.class), context.getEnvironment()))
                        .hasMessage("CREDENTIAL_ADOPTION_LEGACY_CONFIGURED"));
    }
}
