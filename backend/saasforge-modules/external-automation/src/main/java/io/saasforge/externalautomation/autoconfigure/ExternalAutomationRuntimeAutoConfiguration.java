package io.saasforge.externalautomation.autoconfigure;

import io.saasforge.externalautomation.core.ExternalAccountOwner;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.autoconfigure.AsyncTaskRuntimeAutoConfiguration;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.common.id.MybatisPlusIdGenerator;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAutomationAsyncJobTimeoutHook;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyJobResultProcessor;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionJobResultProcessor;
import io.saasforge.externalautomation.adapter.asynctask.ExternalAccountVerifyResultWritebackHandler;
import io.saasforge.externalautomation.adapter.asynctask.ExternalCollectionResultWritebackHandler;
import io.saasforge.externalautomation.adapter.crypto.AesGcmExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.adapter.crypto.KeyringExternalCredentialCipher;
import io.saasforge.externalautomation.adapter.lock.redisson.RedissonExternalAccountLockRegistry;
import io.saasforge.externalautomation.adapter.managedfunction.ExternalSiteOperationDefinitionProvider;
import io.saasforge.externalautomation.adapter.sandbox.SandboxExternalAutomationInvocationAdapter;
import io.saasforge.externalautomation.adapter.todo.TodoExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.application.ExternalAutomationInvocationOrchestrator;
import io.saasforge.externalautomation.application.ExternalAuthChallengeService;
import io.saasforge.externalautomation.application.ExternalCollectionTaskService;
import io.saasforge.externalautomation.application.ExternalOperationRegistry;
import io.saasforge.externalautomation.application.ExternalSiteAccountService;
import io.saasforge.externalautomation.application.InMemoryExternalOperationRegistry;
import io.saasforge.externalautomation.port.ExternalAccountLockRegistry;
import io.saasforge.externalautomation.port.ExternalAuthChallengeRepository;
import io.saasforge.externalautomation.port.ExternalAutomationCredentialLeaseCodec;
import io.saasforge.externalautomation.port.ExternalAutomationInvocationPort;
import io.saasforge.externalautomation.port.ExternalAutomationManualReviewQueue;
import io.saasforge.externalautomation.port.ExternalCredentialCipher;
import io.saasforge.externalautomation.port.ExternalAccountOwnershipChecker;
import io.saasforge.externalautomation.port.ExternalSiteAccountRepository;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSelector;
import io.saasforge.managedfunction.application.ManagedFunctionRouteSource;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import io.saasforge.managedfunction.autoconfigure.ManagedFunctionAutoConfiguration;
import io.saasforge.sandbox.application.execution.SandboxExecutionFacade;
import io.saasforge.todo.autoconfigure.TodoPersistenceAutoConfiguration;
import io.saasforge.todo.port.TodoRepository;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

@AutoConfiguration(after = {
        ExternalAutomationPersistenceAutoConfiguration.class,
        AsyncTaskRuntimeAutoConfiguration.class,
        TodoPersistenceAutoConfiguration.class,
        ManagedFunctionAutoConfiguration.class
})
@ConditionalOnClass(ExternalSiteAccountService.class)
@ConditionalOnProperty(prefix = "saasforge.external-automation", name = "enabled", havingValue = "true")
@ConditionalOnBean({
        ExternalSiteAccountRepository.class, ExternalAuthChallengeRepository.class,
        AsyncJobService.class, AsyncJobControlService.class, RedissonClient.class
})
@EnableConfigurationProperties(ExternalAutomationProperties.class)
public class ExternalAutomationRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ExternalSiteOperationDefinitionProvider.class)
    public ExternalSiteOperationDefinitionProvider externalSiteOperationDefinitionProvider() {
        return new ExternalSiteOperationDefinitionProvider();
    }

    @Bean
    @ConditionalOnMissingBean(ExternalCredentialCipher.class)
    public ExternalCredentialCipher externalCredentialCipher(ExternalAutomationProperties properties) {
        properties.validate();
        return new KeyringExternalCredentialCipher(
                properties.getEncryptionKeyVersion(), properties.getEncryptionKey(), properties.getDecryptionKeys()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAutomationCredentialLeaseCodec.class)
    public ExternalAutomationCredentialLeaseCodec externalAutomationCredentialLeaseCodec(ExternalAutomationProperties properties) {
        properties.validate();
        return new AesGcmExternalAutomationCredentialLeaseCodec(properties.getFunctionTransportEncryptionKey());
    }

    @Bean
    @ConditionalOnBean({
            ManagedFunctionService.class,
            ManagedFunctionRouteSource.class,
            ManagedFunctionRouteSelector.class
    })
    @ConditionalOnProperty(
            prefix = "saasforge.external-automation",
            name = "execution-mode",
            havingValue = "MANAGED_FUNCTION",
            matchIfMissing = true
    )
    @ConditionalOnMissingBean(ExternalAutomationInvocationPort.class)
    public ExternalAutomationInvocationOrchestrator externalAutomationInvocationOrchestrator(
            AsyncJobRepository jobRepository,
            AsyncJobProgressService progressService,
            ManagedFunctionService managedFunctionService,
            ManagedFunctionRouteSource routeSource,
            ManagedFunctionRouteSelector managedFunctionRouteSelector,
            ObjectMapper objectMapper,
            Clock clock
    ) {
        return new ExternalAutomationInvocationOrchestrator(
                jobRepository, progressService, managedFunctionService, routeSource,
                managedFunctionRouteSelector, objectMapper, clock
        );
    }

    @Bean
    @ConditionalOnProperty(
            prefix = "saasforge.external-automation",
            name = "execution-mode",
            havingValue = "SANDBOX"
    )
    @ConditionalOnBean(SandboxExecutionFacade.class)
    @ConditionalOnMissingBean(ExternalAutomationInvocationPort.class)
    public SandboxExternalAutomationInvocationAdapter sandboxExternalAutomationInvocationAdapter(
            SandboxExecutionFacade sandboxExecutionFacade,
            ObjectMapper objectMapper,
            ExternalAutomationProperties properties
    ) {
        properties.validate();
        return new SandboxExternalAutomationInvocationAdapter(
                sandboxExecutionFacade,
                objectMapper,
                properties.getSandbox()
        );
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.externalautomation.port.ExternalAccountCredentialPort.class)
    public io.saasforge.externalautomation.port.ExternalAccountCredentialPort unavailableExternalAccountCredentials() {
        return new io.saasforge.externalautomation.adapter.crypto.UnavailableExternalAccountCredentials();
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAccountLockRegistry.class)
    public ExternalAccountLockRegistry externalAccountLockRegistry(RedissonClient redissonClient) {
        return new RedissonExternalAccountLockRegistry(redissonClient);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalSiteAccountService.class)
    public ExternalSiteAccountService externalSiteAccountService(
            ExternalSiteAccountRepository repository,
            io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials,
            ObjectMapper objectMapper,
            Clock clock,
            ExternalAutomationProperties properties,
            ExternalAccountOwnershipChecker ownershipChecker,
            AsyncJobService asyncJobService
    ) {
        return new ExternalSiteAccountService(
                repository, credentials, objectMapper, MybatisPlusIdGenerator::nextId, clock,
                properties.getLoginFingerprintSecret(), ownershipChecker, asyncJobService,
                properties.getCallbackTimeout()
        );
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAccountOwnershipChecker.class)
    public ExternalAccountOwnershipChecker externalAccountOwnershipChecker() {
        return ExternalAccountOwnershipChecker.matchingActor();
    }

    @Bean
    @ConditionalOnMissingBean(ExternalOperationRegistry.class)
    public ExternalOperationRegistry externalOperationRegistry() {
        return new InMemoryExternalOperationRegistry();
    }

    @Bean
    @ConditionalOnMissingBean(ExternalCollectionTaskService.class)
    public ExternalCollectionTaskService externalCollectionTaskService(
            AsyncJobService asyncJobService,
            ExternalOperationRegistry operationRegistry,
            ExternalSiteAccountRepository accountRepository,
            ExternalAutomationProperties properties, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials
    ) {
        return new ExternalCollectionTaskService(asyncJobService, operationRegistry, accountRepository, properties.getCallbackTimeout(), credentials);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAuthChallengeService.class)
    public ExternalAuthChallengeService externalAuthChallengeService(
            ExternalAuthChallengeRepository repository,
            ExternalSiteAccountRepository accounts,
            AsyncJobRepository jobs,
            ExternalAccountOwnershipChecker ownershipChecker,
            ExternalCredentialCipher credentialCipher,
            ObjectProvider<AsyncJobControlService> asyncJobControlService,
            Clock clock,
            ExternalAutomationProperties properties, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials
    ) {
        return new ExternalAuthChallengeService(
                repository, accounts, jobs, ownershipChecker, credentialCipher, MybatisPlusIdGenerator::nextId, asyncJobControlService::getObject,
                clock, properties.getChallengeTtl(), properties.getMaxMfaAttempts(), credentials
        );
    }

    @Bean
    @ConditionalOnMissingBean(name = "externalAuthChallengeExpiryReconciliationContributor")
    public io.saasforge.asynctask.port.AsyncJobReconciliationContributor externalAuthChallengeExpiryReconciliationContributor(
            ExternalAuthChallengeService challengeService
    ) {
        return limit -> {
            if (limit > 0) { challengeService.expireDueChallenges(limit); }
        };
    }



    @Bean
    @ConditionalOnMissingBean(ExternalAccountVerifyJobResultProcessor.class)
    public ExternalAccountVerifyJobResultProcessor externalAccountVerifyJobResultProcessor(ExternalSiteAccountRepository accounts,
                                                                                             ExternalAuthChallengeService challenges,
                                                                                             ExternalAutomationManualReviewQueue reviews,
                                                                                             Clock clock, ExternalAutomationProperties properties, io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials) {
        return new ExternalAccountVerifyJobResultProcessor(accounts, challenges, reviews, clock, properties.getCheckpointMaxBytes(), credentials);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalCollectionJobResultProcessor.class)
    public ExternalCollectionJobResultProcessor externalCollectionJobResultProcessor(io.saasforge.externalautomation.port.ExternalAccountCredentialPort credentials) { return new ExternalCollectionJobResultProcessor(credentials); }

    @Bean
    @ConditionalOnMissingBean(ExternalAccountVerifyResultWritebackHandler.class)
    public ExternalAccountVerifyResultWritebackHandler externalAccountVerifyResultWritebackHandler(@org.springframework.beans.factory.annotation.Qualifier("externalAccountVerifyJobResultProcessor") io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor processor, ObjectMapper mapper) {
        return new ExternalAccountVerifyResultWritebackHandler(processor, mapper);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalCollectionResultWritebackHandler.class)
    public ExternalCollectionResultWritebackHandler externalCollectionResultWritebackHandler(@org.springframework.beans.factory.annotation.Qualifier("externalCollectionJobResultProcessor") io.saasforge.externalautomation.application.ExternalAutomationJobResultProcessor processor, ObjectMapper mapper) {
        return new ExternalCollectionResultWritebackHandler(processor, mapper);
    }



    @Bean
    @ConditionalOnBean(TodoRepository.class)
    @ConditionalOnMissingBean(ExternalAutomationManualReviewQueue.class)
    public ExternalAutomationManualReviewQueue externalAutomationManualReviewQueue(TodoRepository todoRepository, Clock clock) {
        return new TodoExternalAutomationManualReviewQueue(todoRepository, clock);
    }

    @Bean
    @ConditionalOnMissingBean(ExternalAutomationAsyncJobTimeoutHook.class)
    public ExternalAutomationAsyncJobTimeoutHook externalAutomationAsyncJobTimeoutHook(
            ExternalAuthChallengeService challengeService
    ) {
        return new ExternalAutomationAsyncJobTimeoutHook(challengeService);
    }
}
