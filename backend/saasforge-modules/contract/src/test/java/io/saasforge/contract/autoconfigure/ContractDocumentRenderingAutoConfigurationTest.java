package io.saasforge.contract.autoconfigure;

import io.saasforge.contract.adapter.document.DocumentModuleContractRenderPort;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.CompositeDocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateMappingResolver;
import io.saasforge.document.application.DocumentTemplateVariableExtractionService;
import io.saasforge.document.autoconfigure.DocumentContentAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentPublicationAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentRenderingAutoConfiguration;
import io.saasforge.document.autoconfigure.DocumentRuntimeAutoConfiguration;
import io.saasforge.document.port.DocumentTemplateMappingRepository;
import io.saasforge.document.port.DocumentTemplateRepository;
import io.saasforge.document.port.DocumentTemplateRevisionRepository;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;

class ContractDocumentRenderingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    ContractAdapterAutoConfiguration.class,
                    ContractTemplateValidationAutoConfiguration.class,
                    ContractManagementAutoConfiguration.class,
                    DocumentContentAutoConfiguration.class,
                    DocumentPublicationAutoConfiguration.class,
                    DocumentRuntimeAutoConfiguration.class,
                    DocumentRenderingAutoConfiguration.class))
            .withBean(ObjectMapper.class, JsonMapper::new)
            .withBean(AppContextResolver.class, () -> id -> new AppContext(id, "app-" + id, "App", 0L))
            .withBean(DocumentTemplateRepository.class, () -> mock(DocumentTemplateRepository.class))
            .withBean(DocumentTemplateRevisionRepository.class, () -> mock(DocumentTemplateRevisionRepository.class))
            .withBean(DocumentTemplateMappingRepository.class, () -> mock(DocumentTemplateMappingRepository.class))
            .withBean(ContractInstanceRepository.class, () -> mock(ContractInstanceRepository.class))
            .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
            .withBean(ContractTemplateVersionRepository.class, () -> mock(ContractTemplateVersionRepository.class))
            .withBean(ContractTemplateOptionRepository.class, () -> mock(ContractTemplateOptionRepository.class))
            .withBean(ContractSigningEntityRepository.class, () -> mock(ContractSigningEntityRepository.class))
            .withBean(ContractSignerProfileRepository.class, () -> mock(ContractSignerProfileRepository.class))
            .withBean(ContractSigningAuthorizationRepository.class, () -> mock(ContractSigningAuthorizationRepository.class))
            .withBean(ContractSealProfileRepository.class, () -> mock(ContractSealProfileRepository.class));

    @Test
    void defaultDocumentRenderingStageEnablesContractRenderingValidationAndTemplateManagement() {
        runner.withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DocumentPublishedContentReader.class);
                    assertThat(context.getBean(DocumentTemplateMappingResolver.class))
                            .isInstanceOf(CompositeDocumentTemplateMappingResolver.class);
                    assertThat(context).hasSingleBean(DocumentRenderApplicationService.class);
                    assertThat(context).hasSingleBean(DocumentTemplateVariableExtractionService.class);
                    assertThat(context).hasSingleBean(DocumentModuleContractRenderPort.class);
                    assertThat(context).hasSingleBean(ContractTemplateValidationService.class);
                    assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
                    assertThat(mockingDetails(context.getBean(DocumentRenderApplicationService.class)).isMock()).isFalse();
                    assertThat(mockingDetails(context.getBean(DocumentTemplateVariableExtractionService.class)).isMock()).isFalse();
                    assertThat(mockingDetails(context.getBean(ContractTemplateValidationService.class)).isMock()).isFalse();
                });
    }

    @Test
    void missingDocumentFileDependencyKeepsContractRenderingAndValidationUnavailable() {
        runner.run(context -> assertThat(context).hasNotFailed()
                .hasSingleBean(DocumentPublishedContentReader.class)
                .doesNotHaveBean(DocumentRenderApplicationService.class)
                .doesNotHaveBean(DocumentTemplateVariableExtractionService.class)
                .doesNotHaveBean(DocumentModuleContractRenderPort.class)
                .doesNotHaveBean(ContractTemplateValidationService.class)
                .doesNotHaveBean(ContractTemplateApplicationService.class));
    }
}
