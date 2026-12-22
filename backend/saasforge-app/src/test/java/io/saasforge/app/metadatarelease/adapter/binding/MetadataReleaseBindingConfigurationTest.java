package io.saasforge.app.metadatarelease.adapter.binding;

import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.iam.port.IamAppRepository;
import io.saasforge.dataexchange.application.datasource.DataSourceConfigurationRevisionService;
import io.saasforge.dataexchange.application.port.DataSourceConfigurationRevisionRepository;
import io.saasforge.dataexchange.application.port.DataSourceBindingCandidateRepository;
import io.saasforge.dataexchange.application.port.ExchangeDataSourceRepository;
import io.saasforge.app.metadatarelease.config.MetadataReleaseBindingConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MetadataReleaseBindingConfigurationTest {
    @Test
    void resolvesAvailableNativeModulesIndependently() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(MetadataReleaseBindingConfiguration.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .withBean(ExchangeDataSourceRepository.class, () -> mock(ExchangeDataSourceRepository.class))
                .withBean(DataSourceConfigurationRevisionRepository.class, () -> mock(DataSourceConfigurationRevisionRepository.class))
                .withBean(DataSourceConfigurationRevisionService.class, () -> mock(DataSourceConfigurationRevisionService.class))
                .withBean(DataSourceBindingCandidateRepository.class, () -> mock(DataSourceBindingCandidateRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(TenantBindingResolver.class).hasSingleBean(DataSourceBindingResolver.class);
                });
    }

    @Test
    void registersAllAvailableConfiguredProviderBindingsWithoutDependingOnDataExchange() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(MetadataReleaseBindingConfiguration.class))
                .withBean(io.saasforge.ai.port.AiModelProfileRegistry.class, () -> mock(io.saasforge.ai.port.AiModelProfileRegistry.class))
                .withBean(io.saasforge.ai.port.AiModelProfileCapabilityResolver.class, () -> mock(io.saasforge.ai.port.AiModelProfileCapabilityResolver.class))
                .withBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class, () -> mock(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class))
                .withBean(io.saasforge.ai.port.AiModelProfileCatalogRepository.class, () -> mock(io.saasforge.ai.port.AiModelProfileCatalogRepository.class))
                .withBean(io.saasforge.sandbox.provider.SandboxProviderRegistry.class, () -> mock(io.saasforge.sandbox.provider.SandboxProviderRegistry.class))
                .withBean(io.saasforge.agent.port.metadata.AgentMcpConnectionRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentMcpConnectionRepository.class))
                .withBean(io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository.class, () -> mock(io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository.class))
                .withBean(io.saasforge.agent.port.mcp.AgentMcpClient.class, () -> mock(io.saasforge.agent.port.mcp.AgentMcpClient.class))
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(ModelProfileBindingResolver.class)
                            .hasSingleBean(SandboxProviderBindingResolver.class);
                    assertThat(context.getBeansOfType(McpBindingResolver.class).values())
                            .extracting(McpBindingResolver::kind).containsExactlyInAnyOrder(
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.MCP_TOOL,
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.MCP_RESOURCE,
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.MCP_RESOURCE_TEMPLATE,
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.MCP_PROMPT);
                });
    }

    @Test
    void modelBindingRequiresTheAppCatalogToDetermineTheActualOwner() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(MetadataReleaseBindingConfiguration.class))
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class,
                        () -> mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class))
                .withBean(io.saasforge.ai.port.AiModelProfileRegistry.class,
                        () -> mock(io.saasforge.ai.port.AiModelProfileRegistry.class))
                .withBean(io.saasforge.ai.port.AiModelProfileCapabilityResolver.class,
                        () -> mock(io.saasforge.ai.port.AiModelProfileCapabilityResolver.class))
                .withBean(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class,
                        () -> mock(io.saasforge.ai.port.AiModelDeploymentRevisionPort.class))
                .run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(ModelProfileBindingResolver.class));
    }

    @Test
    void registersSigningPermissionsScopesBusinessExecutorsAndMessagingIndependently() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(MetadataReleaseBindingConfiguration.class))
                .withBean(io.saasforge.contract.application.ContractSigningIdentityApplicationService.class,
                        () -> mock(io.saasforge.contract.application.ContractSigningIdentityApplicationService.class))
                .withBean(io.saasforge.iam.application.IamPermissionBindingCatalog.class, () -> mock(io.saasforge.iam.application.IamPermissionBindingCatalog.class))
                .withBean(io.saasforge.notification.port.NotificationProviderBindingCatalog.class, () -> mock(io.saasforge.notification.port.NotificationProviderBindingCatalog.class))
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(PermissionBindingResolver.class)
                            .hasSingleBean(DataScopeBindingResolver.class).hasSingleBean(BusinessReferenceBindingResolver.class)
                            .hasSingleBean(ExecutorBindingResolver.class).hasSingleBean(MessageProviderBindingResolver.class);
                    assertThat(context.getBeansOfType(SigningBindingResolver.class).values()).extracting(SigningBindingResolver::kind)
                            .containsExactlyInAnyOrder(io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_ENTITY,
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SIGNER,
                                    io.saasforge.metadatarelease.core.model.BindingValue.Kind.SIGNING_SEAL);
                });
    }

    @Test
    void missingOptionalNativeModuleDoesNotCreateAnUnusableResolver() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class, () -> org.mockito.Mockito.mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class)).withConfiguration(AutoConfigurations.of(MetadataReleaseBindingConfiguration.class))
                .withBean(IamAuthenticationService.class, () -> mock(IamAuthenticationService.class))
                .withBean(IamAppRepository.class, () -> mock(IamAppRepository.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(TenantBindingResolver.class).doesNotHaveBean(DataSourceBindingResolver.class);
                });
    }
}
