package io.saasforge.agent.autoconfigure;

import io.saasforge.agent.application.policy.AgentPolicyInstallationService;
import io.saasforge.agent.core.policy.PlatformHardPolicy;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {AgentPersistenceAutoConfiguration.class, AgentFoundationAutoConfiguration.class},
        afterName = {"io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration",
                "io.saasforge.metadatarelease.autoconfigure.NativeInstallationJournalAutoConfiguration"})
@ConditionalOnBean({AgentPolicyRepository.class, AgentReleaseRepository.class, AgentCapabilityRepository.class,
        PlatformHardPolicy.class, MetadataOwnerAuthorizationPort.class, NativeInstallationJournal.class, Clock.class})
public class AgentPolicyInstallationAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(AgentPolicyInstallationService.class)
    AgentPolicyInstallationService agentPolicyInstallationService(AgentPolicyRepository policies, AgentReleaseRepository releases,
            AgentCapabilityRepository capabilities, PlatformHardPolicy limits, MetadataOwnerAuthorizationPort authority,
            NativeInstallationJournal journal, Clock clock) {
        return new AgentPolicyInstallationService(policies, releases, capabilities, limits, authority, journal, clock);
    }
}
