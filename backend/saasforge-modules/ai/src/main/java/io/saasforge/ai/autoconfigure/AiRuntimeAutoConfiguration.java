package io.saasforge.ai.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.common.http.ProviderHttpCredentials;
import io.saasforge.ai.adapter.asynctask.AiAsyncJobHandler;
import io.saasforge.ai.adapter.asynctask.AiInvocationAsyncJobHook;
import io.saasforge.ai.adapter.config.PropertiesAiModelProfileRegistry;
import io.saasforge.ai.adapter.file.FileApplicationServiceModelInputAdapter;
import io.saasforge.ai.adapter.provider.managedfunction.AiChatCompletionFunctionDefinitionProvider;
import io.saasforge.ai.adapter.provider.managedfunction.AiChatCompletionLocalExecutor;
import io.saasforge.ai.adapter.provider.managedfunction.ManagedFunctionModelProvider;
import io.saasforge.ai.adapter.provider.openaicompatible.OpenAiCompatibleModelProvider;
import io.saasforge.ai.adapter.schema.NetworkntAiOutputValidator;
import io.saasforge.ai.application.AiExecutionService;
import io.saasforge.ai.application.AiInvocationLifecycleService;
import io.saasforge.ai.application.AiPlannerEnvelopeCodec;
import io.saasforge.ai.application.DefaultAiModelProfileCapabilityResolver;
import io.saasforge.ai.application.GovernedModelTurnService;
import io.saasforge.ai.port.AiInvocationRepository;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.ai.port.AiModelProvider;
import io.saasforge.ai.port.AiOutputValidator;
import io.saasforge.ai.port.AiPromptTemplateRepository;
import io.saasforge.ai.port.AiUseCaseRepository;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.managedfunction.application.ManagedFunctionService;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.time.Clock;
import java.util.List;

@AutoConfiguration(after = AiPersistenceAutoConfiguration.class)
@EnableConfigurationProperties(AiProperties.class)
@ConditionalOnProperty(prefix = "saasforge.ai", name = "enabled", havingValue = "true")
public class AiRuntimeAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    AiOutputValidator aiOutputValidator(ObjectMapper objectMapper) {
        return new NetworkntAiOutputValidator(objectMapper);
    }

    @Bean
    @ConditionalOnMissingBean
    AiModelProfileRegistry aiModelProfileRegistry(AiProperties properties) {
        properties.validate();
        return new PropertiesAiModelProfileRegistry(properties);
    }

    @Bean
    @ConditionalOnMissingBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class)
    io.saasforge.ai.port.AiModelDeploymentRevisionPort aiModelDeploymentRevisionPort(AiProperties properties, ObjectProvider<ProviderHttpCredentials> credentials) {
        return new io.saasforge.ai.adapter.config.PropertiesAiModelDeploymentRevision(properties, credentials::getIfAvailable);
    }

    @Bean
    @ConditionalOnMissingBean(AiModelProvider.class)
    AiModelProvider aiModelProvider(
            AiProperties properties,
            ObjectMapper objectMapper,
            ObjectProvider<ManagedFunctionService> managedFunctionService,
            ObjectProvider<ProviderHttpCredentials> credentials
    ) {
        properties.validate();
        if (AiProperties.PROTOCOL_OPENAI_COMPATIBLE.equals(properties.getProtocol())) {
            var gateway = properties.environmentGateway();
            if (gateway != null) {
                return OpenAiCompatibleModelProvider.forEnvironmentGateway(properties.getProvider(), objectMapper, gateway);
            }
            var authorizer = credentials.getIfAvailable();
            if (authorizer == null) throw new IllegalArgumentException("AI HTTP provider credentials are unavailable");
            var route = properties.openAiSelection(false).resolve(authorizer);
            return new OpenAiCompatibleModelProvider(authorizer.httpClient(), objectMapper, route, authorizer);
        }
        if (AiProperties.PROTOCOL_MANAGED_FUNCTION.equals(properties.getProtocol())) {
            ManagedFunctionService service = managedFunctionService.getIfAvailable();
            if (service == null) {
                throw new IllegalArgumentException(
                        "ManagedFunctionService is required when saasforge.ai.protocol=managed-function");
            }
            return new ManagedFunctionModelProvider(
                    properties.getProvider(),
                    properties.getManagedFunction().getFunctionCode(),
                    service,
                    objectMapper,
                    properties.getManagedFunction().getLocalProviderId() != null
            );
        }
        throw new IllegalArgumentException("unsupported AI protocol: " + properties.getProtocol());
    }

    @Bean
    @ConditionalOnMissingBean
    AiModelProfileCapabilityResolver aiModelProfileCapabilityResolver(
            AiModelProfileRegistry modelProfileRegistry,
            List<AiModelProvider> providers
    ) {
        return new DefaultAiModelProfileCapabilityResolver(modelProfileRegistry, providers);
    }

    @Bean
    @ConditionalOnMissingBean
    AiChatCompletionFunctionDefinitionProvider aiChatCompletionFunctionDefinitionProvider(AiProperties properties) {
        return new AiChatCompletionFunctionDefinitionProvider(properties.getRequestTimeout());
    }

    @Bean
    @ConditionalOnMissingBean
    AiChatCompletionLocalExecutor aiChatCompletionLocalExecutor(AiProperties properties, ObjectMapper objectMapper,
            ObjectProvider<ProviderHttpCredentials> credentials) {
        if (!AiProperties.PROTOCOL_MANAGED_FUNCTION.equals(properties.getProtocol())
                || properties.getManagedFunction().getLocalProviderId() == null) {
            return new AiChatCompletionLocalExecutor(objectMapper, null);
        }
        var authorizer = credentials.getObject();
        var route = properties.localOpenAiSelection().resolve(authorizer);
        return new AiChatCompletionLocalExecutor(objectMapper,
                new OpenAiCompatibleModelProvider(authorizer.httpClient(), objectMapper, route, authorizer));
    }

    @Bean
    @ConditionalOnMissingBean
    AiPlannerEnvelopeCodec aiPlannerEnvelopeCodec(
            ObjectMapper objectMapper,
            AiOutputValidator outputValidator
    ) {
        return new AiPlannerEnvelopeCodec(objectMapper, outputValidator);
    }

    @Bean
    @ConditionalOnBean(AiInvocationLifecycleService.class)
    @ConditionalOnMissingBean
    GovernedModelTurnService governedModelTurnService(
            AiModelProfileCapabilityResolver modelProfileResolver,
            AiInvocationLifecycleService lifecycleService,
            AiPlannerEnvelopeCodec plannerEnvelopeCodec,
            ObjectMapper objectMapper,
            AiProperties properties
    ) {
        return new GovernedModelTurnService(
                modelProfileResolver,
                lifecycleService,
                plannerEnvelopeCodec,
                objectMapper,
                properties.getRequestTimeout(),
                properties.getMaxAttempts()
        );
    }

    @Bean
    @ConditionalOnBean({AiUseCaseRepository.class, AiPromptTemplateRepository.class, AiInvocationLifecycleService.class, AsyncJobService.class})
    @ConditionalOnMissingBean
    AiExecutionService aiExecutionService(
            AiUseCaseRepository useCases,
            AiPromptTemplateRepository templates,
            AiInvocationLifecycleService lifecycleService,
            AiModelProfileCapabilityResolver modelProfileResolver,
            AiOutputValidator validator,
            ObjectMapper objectMapper,
            AiProperties properties,
            AsyncJobService asyncJobService
    ) {
        return new AiExecutionService(
                useCases,
                templates,
                lifecycleService,
                modelProfileResolver,
                validator,
                objectMapper,
                Clock.systemUTC(),
                properties,
                asyncJobService
        );
    }

    @Bean
    @ConditionalOnBean(FileApplicationService.class)
    @ConditionalOnMissingBean
    FileApplicationServiceModelInputAdapter fileModelInputPort(
            FileApplicationService fileApplicationService,
            io.saasforge.security.AppContextResolver appContextResolver
    ) {
        return new FileApplicationServiceModelInputAdapter(fileApplicationService, appContextResolver);
    }

    @Bean
    @ConditionalOnBean({AiInvocationRepository.class, AiInvocationLifecycleService.class})
    @ConditionalOnMissingBean
    AiAsyncJobHandler aiAsyncJobHandler(
            AiInvocationRepository invocations,
            AiInvocationLifecycleService lifecycleService,
            AiModelProfileCapabilityResolver modelProfileResolver,
            AiOutputValidator validator,
            ObjectMapper objectMapper
    ) {
        return new AiAsyncJobHandler(invocations, lifecycleService, modelProfileResolver, validator, objectMapper, Clock.systemUTC());
    }

    @Bean
    @ConditionalOnBean(AiInvocationLifecycleService.class)
    @ConditionalOnMissingBean
    AiInvocationAsyncJobHook aiInvocationAsyncJobHook(
            AiInvocationLifecycleService lifecycleService,
            ObjectMapper objectMapper
    ) {
        return new AiInvocationAsyncJobHook(lifecycleService, objectMapper);
    }

}
