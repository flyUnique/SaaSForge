package io.saasforge.app.metadatarelease.config;

import io.saasforge.agent.autoconfigure.AgentPersistenceAutoConfiguration;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.LocalTrustedCapabilityBindingProvider;
import io.saasforge.ai.autoconfigure.AiRuntimeAutoConfiguration;
import io.saasforge.ai.port.AiModelDeploymentRevisionPort;
import io.saasforge.ai.port.AiModelProfileCapabilityResolver;
import io.saasforge.ai.port.AiModelProfileRegistry;
import io.saasforge.app.agent.config.AgentMcpRuntimeAutoConfiguration;
import io.saasforge.app.agent.config.AgentTodoToolAutoConfiguration;
import io.saasforge.app.metadatarelease.adapter.binding.BusinessReferenceBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.DataScopeBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.DataSourceBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.ExecutorBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.McpBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.MessageProviderBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.PermissionBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.SandboxProviderBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.SigningBindingResolver;
import io.saasforge.app.metadatarelease.adapter.binding.TenantBindingResolver;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.autoconfigure.ContractManagementAutoConfiguration;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.dataexchange.autoconfigure.DataExchangeDataSourceAutoConfiguration;
import io.saasforge.dataexchange.autoconfigure.DataExchangePersistenceAutoConfiguration;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.application.IamPermissionBindingCatalog;
import io.saasforge.iam.autoconfigure.IamPersistenceAutoConfiguration;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.metadatarelease.core.model.BindingValue.Kind;
import io.saasforge.metadatarelease.port.BusinessReferenceBindingProvider;
import io.saasforge.notification.autoconfigure.NotificationProviderBindingAutoConfiguration;
import io.saasforge.notification.port.NotificationProviderBindingCatalog;
import io.saasforge.sandbox.autoconfigure.SandboxRuntimeAutoConfiguration;
import io.saasforge.sandbox.provider.SandboxProviderRegistry;
import java.time.Clock;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = {IamPersistenceAutoConfiguration.class, DataExchangePersistenceAutoConfiguration.class,
        DataExchangeDataSourceAutoConfiguration.class, AiRuntimeAutoConfiguration.class,
        AgentPersistenceAutoConfiguration.class,
        AgentMcpRuntimeAutoConfiguration.class,
        SandboxRuntimeAutoConfiguration.class,
        ContractManagementAutoConfiguration.class,
        NotificationProviderBindingAutoConfiguration.class,
        AgentTodoToolAutoConfiguration.class})
public class MetadataReleaseBindingConfiguration {
    @Bean
    @ConditionalOnBean(SandboxProviderRegistry.class)
    @ConditionalOnMissingBean(SandboxProviderBindingResolver.class)
    SandboxProviderBindingResolver sandboxProviderBindingResolver(
            SandboxProviderRegistry providers) {
        return new SandboxProviderBindingResolver(providers);
    }

    @Bean
    @ConditionalOnBean({AgentMcpConnectionRepository.class,
            AgentMcpBindingCandidateRepository.class, AgentMcpClient.class})
    @ConditionalOnMissingBean(name = "mcpToolBindingResolver")
    McpBindingResolver mcpToolBindingResolver(
            AgentMcpConnectionRepository connections,
            AgentMcpBindingCandidateRepository candidates,
            AgentMcpClient client) {
        return new McpBindingResolver(
                Kind.MCP_TOOL, connections, candidates, client);
    }

    @Bean
    @ConditionalOnBean({AgentMcpConnectionRepository.class,
            AgentMcpBindingCandidateRepository.class, AgentMcpClient.class})
    @ConditionalOnMissingBean(name = "mcpResourceBindingResolver")
    McpBindingResolver mcpResourceBindingResolver(
            AgentMcpConnectionRepository connections,
            AgentMcpBindingCandidateRepository candidates,
            AgentMcpClient client) {
        return new McpBindingResolver(
                Kind.MCP_RESOURCE, connections, candidates, client);
    }

    @Bean
    @ConditionalOnBean({AgentMcpConnectionRepository.class,
            AgentMcpBindingCandidateRepository.class, AgentMcpClient.class})
    @ConditionalOnMissingBean(name = "mcpResourceTemplateBindingResolver")
    McpBindingResolver mcpResourceTemplateBindingResolver(
            AgentMcpConnectionRepository connections,
            AgentMcpBindingCandidateRepository candidates,
            AgentMcpClient client) {
        return new McpBindingResolver(
                Kind.MCP_RESOURCE_TEMPLATE, connections, candidates, client);
    }

    @Bean
    @ConditionalOnBean({AgentMcpConnectionRepository.class,
            AgentMcpBindingCandidateRepository.class, AgentMcpClient.class})
    @ConditionalOnMissingBean(name = "mcpPromptBindingResolver")
    McpBindingResolver mcpPromptBindingResolver(
            AgentMcpConnectionRepository connections,
            AgentMcpBindingCandidateRepository candidates,
            AgentMcpClient client) {
        return new McpBindingResolver(
                Kind.MCP_PROMPT, connections, candidates, client);
    }

    @Bean
    @ConditionalOnBean({AiModelProfileRegistry.class,
            AiModelProfileCapabilityResolver.class, AiModelDeploymentRevisionPort.class,
            io.saasforge.ai.port.AiModelProfileCatalogRepository.class})
    @ConditionalOnMissingBean(ModelProfileBindingResolver.class)
    ModelProfileBindingResolver modelProfileBindingResolver(
            AiModelProfileRegistry profiles, AiModelProfileCapabilityResolver capabilities,
            AiModelDeploymentRevisionPort deployments,
            io.saasforge.ai.port.AiModelProfileCatalogRepository catalog) {
        return new ModelProfileBindingResolver(profiles, capabilities, deployments, catalog);
    }

    @Bean
    @ConditionalOnBean({IamAuthenticationService.class, IamAppRepository.class})
    @ConditionalOnMissingBean(TenantBindingResolver.class)
    TenantBindingResolver tenantBindingResolver(IamAuthenticationService authentication, IamAppRepository apps) {
        return new TenantBindingResolver(authentication, apps);
    }

    @Bean
    @ConditionalOnBean({ExchangeDataSourceRepository.class, DataSourceConfigurationRevisionRepository.class,
            DataSourceConfigurationRevisionService.class, DataSourceBindingCandidateRepository.class})
    @ConditionalOnMissingBean(DataSourceBindingResolver.class)
    DataSourceBindingResolver dataSourceBindingResolver(ExchangeDataSourceRepository sources,
            DataSourceConfigurationRevisionRepository revisions, DataSourceConfigurationRevisionService validation,
            DataSourceBindingCandidateRepository candidates) {
        return new DataSourceBindingResolver(sources, revisions, validation, candidates);
    }
    @Bean
    @ConditionalOnBean(IamPermissionBindingCatalog.class)
    @ConditionalOnMissingBean(PermissionBindingResolver.class)
    PermissionBindingResolver permissionBindingResolver(
            IamPermissionBindingCatalog catalog) {
        return new PermissionBindingResolver(catalog);
    }

    @Bean
    @ConditionalOnBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)
    @ConditionalOnMissingBean(DataScopeBindingResolver.class)
    DataScopeBindingResolver dataScopeBindingResolver(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort authorization) {
        return new DataScopeBindingResolver(authorization);
    }

    @Bean
    @ConditionalOnMissingBean(BusinessReferenceBindingResolver.class)
    BusinessReferenceBindingResolver businessReferenceBindingResolver(
            ObjectProvider<BusinessReferenceBindingProvider> providers) {
        return new BusinessReferenceBindingResolver(providers.orderedStream().toList());
    }

    @Bean
    @ConditionalOnMissingBean(ExecutorBindingResolver.class)
    ExecutorBindingResolver executorBindingResolver(
            ObjectProvider<LocalTrustedCapabilityBindingProvider> providers) {
        return new ExecutorBindingResolver(providers.orderedStream().toList());
    }

    @Bean
    @ConditionalOnBean(NotificationProviderBindingCatalog.class)
    @ConditionalOnMissingBean(MessageProviderBindingResolver.class)
    MessageProviderBindingResolver messageProviderBindingResolver(
            NotificationProviderBindingCatalog catalog) {
        return new MessageProviderBindingResolver(catalog);
    }

    @Bean
    @ConditionalOnBean({ContractSigningIdentityApplicationService.class, Clock.class})
    @ConditionalOnMissingBean(name = "signingEntityBindingResolver")
    SigningBindingResolver signingEntityBindingResolver(
            ContractSigningIdentityApplicationService identities, Clock clock) {
        return new SigningBindingResolver(
                Kind.SIGNING_ENTITY, identities, clock);
    }

    @Bean
    @ConditionalOnBean({ContractSigningIdentityApplicationService.class, Clock.class})
    @ConditionalOnMissingBean(name = "signingSignerBindingResolver")
    SigningBindingResolver signingSignerBindingResolver(
            ContractSigningIdentityApplicationService identities, Clock clock) {
        return new SigningBindingResolver(
                Kind.SIGNING_SIGNER, identities, clock);
    }

    @Bean
    @ConditionalOnBean({ContractSigningIdentityApplicationService.class, Clock.class})
    @ConditionalOnMissingBean(name = "signingSealBindingResolver")
    SigningBindingResolver signingSealBindingResolver(
            ContractSigningIdentityApplicationService identities, Clock clock) {
        return new SigningBindingResolver(
                Kind.SIGNING_SEAL, identities, clock);
    }

}
