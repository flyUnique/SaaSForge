package io.saasforge.agent.application.policy;

import io.saasforge.agent.autoconfigure.AgentPolicyInstallationAutoConfiguration;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AgentPolicyInstallationConfigurationTest {
    @Test void requiresFreshOwnershipAuthorizationAndAssemblesWithAllNativePorts() {
        var runner = new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(AgentPolicyInstallationAutoConfiguration.class))
                .withBean(AgentPolicyRepository.class, () -> mock(AgentPolicyRepository.class))
                .withBean(AgentReleaseRepository.class, () -> mock(AgentReleaseRepository.class))
                .withBean(AgentCapabilityRepository.class, () -> mock(AgentCapabilityRepository.class))
                .withBean(PlatformHardPolicy.class, AgentPolicyInstallationServiceTest::hardPolicy)

                .withBean(NativeInstallationJournal.class, () -> mock(NativeInstallationJournal.class))
                .withBean(Clock.class, Clock::systemUTC);
        runner.run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(AgentPolicyInstallationService.class));
        runner.withBean(MetadataOwnerAuthorizationPort.class, () -> mock(MetadataOwnerAuthorizationPort.class))
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(AgentPolicyInstallationService.class));
    }
}
