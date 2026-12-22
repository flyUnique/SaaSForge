package io.saasforge.app.metadatapublication.adapter.platform;

import io.saasforge.app.metadatapublication.config.PlatformMetadataPublicationConfiguration;
import io.saasforge.cache.adapter.metadata.CachePolicyMetadataAccessPolicy;
import io.saasforge.cache.application.CachePolicyManagementService;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.fileparsing.application.profile.FileParseProfileManagementApplicationService;
import io.saasforge.iam.application.IamTenantAppInitializationService;
import io.saasforge.metadatarelease.port.publication.MetadataPublicationProvider;
import io.saasforge.notification.application.NotificationApplicationService;
import io.saasforge.workflow.port.WorkflowTemplateManagementUseCase;
import io.saasforge.workflow.port.WorkflowTemplateReleaseFinalizer;
import io.saasforge.workflow.port.WorkflowTemplateRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.transaction.PlatformTransactionManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PlatformMetadataPublicationConfigurationTest {
    @Test void optionalModulesDoNotRegisterUnbackedPublicationActions() {
        runner().run(context -> assertThat(context).hasNotFailed().doesNotHaveBean(MetadataPublicationProvider.class));
    }
    @Test void eachPresentNativeCapabilityRegistersItsPublicationProvider() {
        runner().withBean(CachePolicyManagementService.class, () -> mock(CachePolicyManagementService.class))
                .withBean(CachePolicyMetadataAccessPolicy.class, () -> mock(CachePolicyMetadataAccessPolicy.class))
                .withBean(NotificationApplicationService.class, () -> mock(NotificationApplicationService.class))
                .withBean(FileParseProfileManagementApplicationService.class, () -> mock(FileParseProfileManagementApplicationService.class))
                .withBean(ContractTemplateApplicationService.class, () -> mock(ContractTemplateApplicationService.class))
                .withBean(IamTenantAppInitializationService.class, () -> mock(IamTenantAppInitializationService.class))
                .withBean(WorkflowTemplateManagementUseCase.class, () -> mock(WorkflowTemplateManagementUseCase.class))
                .withBean(WorkflowTemplateRepository.class, () -> mock(WorkflowTemplateRepository.class))
                .withBean(WorkflowTemplateReleaseFinalizer.class, () -> mock(WorkflowTemplateReleaseFinalizer.class))
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBeansOfType(MetadataPublicationProvider.class).values())
                            .extracting(MetadataPublicationProvider::resourceType).containsExactlyInAnyOrder(
                                    "CACHE_POLICY", "MESSAGE_TEMPLATE", "MESSAGE_EVENT_RULE", "WORKFLOW_TEMPLATE", "FILE_PARSE_PROFILE", "CONTRACT_TEMPLATE", "IAM_INITIALIZATION_TEMPLATE");
                });
    }
    private ApplicationContextRunner runner() {
        return new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(PlatformMetadataPublicationConfiguration.class));
    }
}
