package io.saasforge.externalautomation.autoconfigure;

import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobResultProcessor;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobResultProcessor;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import tools.jackson.databind.ObjectMapper;
import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after=ExternalAutomationRuntimeAutoConfiguration.class)
@ConditionalOnBean(value={ExternalAutomationInvocationPort.class,ExternalAuthChallengeService.class}, name={"externalAccountVerifyJobResultProcessor","externalCollectionJobResultProcessor"})
public class ExternalAutomationInvocationHandlersAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean(ExternalAccountVerifyJobHandler.class)
    public ExternalAccountVerifyJobHandler externalAccountVerifyJobHandler(
            ExternalSiteAccountRepository accountRepository,
            ExternalAutomationInvocationPort invocationPort,
            ExternalAuthChallengeService challengeService,
            io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec,
            ObjectMapper objectMapper,
            ExternalAutomationManualReviewQueue manualReviewQueue,
            ExternalAccountLockRegistry lockRegistry,
            Clock clock,
            ExternalAutomationProperties properties,
            @org.springframework.beans.factory.annotation.Qualifier("externalAccountVerifyJobResultProcessor") io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor
    ) {
        return new ExternalAccountVerifyJobHandler(
                accountRepository, invocationPort, challengeService, credentials, credentialLeaseCodec, objectMapper, manualReviewQueue, lockRegistry,
                clock, properties.getCheckpointMaxBytes(), resultProcessor
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExternalCollectionJobHandler.class)
    public ExternalCollectionJobHandler externalCollectionJobHandler(
            ExternalAutomationInvocationPort invocationPort,
            ObjectMapper objectMapper,
            ExternalSiteAccountRepository accountRepository,
            io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials,
            ExternalAutomationCredentialLeaseCodec credentialLeaseCodec,
            ExternalAccountLockRegistry lockRegistry,
            Clock clock,
            ExternalAutomationProperties properties,
            @org.springframework.beans.factory.annotation.Qualifier("externalCollectionJobResultProcessor") io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor resultProcessor
    ) {
        return new ExternalCollectionJobHandler(
                invocationPort, objectMapper, accountRepository, credentials, credentialLeaseCodec, lockRegistry, clock, resultProcessor
        );
    }
}
