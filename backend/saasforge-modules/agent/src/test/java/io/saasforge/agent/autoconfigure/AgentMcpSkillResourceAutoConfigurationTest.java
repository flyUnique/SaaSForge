package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.mcp.AgentMcpSkillResourceAdmission;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class AgentMcpSkillResourceAutoConfigurationTest {
    private final AgentMcpConnectionRepository connections = mock(AgentMcpConnectionRepository.class);
    private final AgentMcpClient client = mock(AgentMcpClient.class);
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(AgentMcpSkillResourceAutoConfiguration.class))

            .withBean(AgentMcpConnectionRepository.class, () -> connections)
            .withBean(MetadataOwnerAuthorizationPort.class, () -> authority);
    private String manifest() {
        return "saasforge.agent.mcp-skill-resource-manifest="
                + io.saasforge.common.crypto.Sha256Digests.bytes("controlled assembly fixture".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    @Test void completeDeclaredDeploymentRegistersAdmissionWithoutExternalInspection() {
        runner.withBean(AgentMcpClient.class, () -> client).withPropertyValues(manifest()).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(AgentSkillResourcePort.class);
            assertThat(context.getBean(AgentSkillResourcePort.class)).isInstanceOf(AgentMcpSkillResourceAdmission.class);
            verifyNoInteractions(connections, client, authority);
        });
    }
    @Test void missingDeploymentDoesNotFabricateResourceEvidence() {
        runner.withBean(AgentMcpClient.class, () -> client).run(context ->
                assertThat(context).hasNotFailed().doesNotHaveBean(AgentSkillResourcePort.class));
    }
    @Test void skillsWithoutMcpReferencesRegisterWithoutAnMcpClient() {
        runner.withPropertyValues(manifest()).run(context ->
                assertThat(context).hasNotFailed().hasSingleBean(AgentSkillResourcePort.class));
    }

    @Test void invalidDeploymentDigestFailsAssembly() {
        runner.withBean(AgentMcpClient.class, () -> client)
                .withPropertyValues("saasforge.agent.mcp-skill-resource-manifest=invalid")
                .run(context -> assertThat(context).hasFailed());
    }
}
