package io.saasforge.agent.autoconfigure;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.context.annotation.ImportCandidates;
import java.util.stream.StreamSupport;
import static org.assertj.core.api.Assertions.assertThat;

class AgentNativeInstallationDiscoveryTest {
    @Test
    void nativeServicesAndMcpResourceAdmissionAreDiscoverableInNormalBootApplications() {
        var candidates = StreamSupport.stream(ImportCandidates.load(AutoConfiguration.class,
                getClass().getClassLoader()).spliterator(), false).toList();
        assertThat(candidates).contains(
                AgentLocalCapabilityDeploymentAutoConfiguration.class.getName(),
                AgentCapabilityDeploymentAutoConfiguration.class.getName(),
                AgentCapabilityInstallationAutoConfiguration.class.getName(),
                AgentPolicyInstallationAutoConfiguration.class.getName(),
                AgentReleaseInstallationAutoConfiguration.class.getName(),
                AgentSkillInstallationAutoConfiguration.class.getName(),
                "io.saasforge.agent.autoconfigure.AgentMcpSkillResourceAutoConfiguration");
    }
}
