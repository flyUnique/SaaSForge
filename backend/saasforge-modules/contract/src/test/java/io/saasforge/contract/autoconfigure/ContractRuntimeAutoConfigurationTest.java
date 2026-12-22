package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.document.DocumentModuleContractRenderPort;
import io.saasforge.contract.adapter.esign.ContractEsignBindingSubjectResolver;
import io.saasforge.contract.adapter.esign.ContractEsignEventListener;
import io.saasforge.contract.adapter.file.FileModuleContractFilePort;
import io.saasforge.contract.adapter.messaging.ContractGenerateFailureHook;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.adapter.retention.ContractTemplatePreviewFileRetentionContributor;
import io.saasforge.contract.application.ContractApplicationService;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractGenerationAttemptFence;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.application.ContractSigningIdentityApplicationService;
import io.saasforge.contract.application.ContractSigningInstructionFactory;
import io.saasforge.contract.application.ContractSigningSelectionResolver;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentRenderApplicationService;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.saasforge.esign.application.EsignApplicationService;
import io.saasforge.esign.port.EsignBindingSubjectResolverPort;
import io.saasforge.esign.port.EsignFlowRepository;
import io.saasforge.event.publisher.EventPublisher;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.application.TemporaryFileLifecycleApplicationService;
import io.saasforge.file.port.FileRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractRuntimeAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(
                    ContractAdapterAutoConfiguration.class,
                    ContractTemplateValidationAutoConfiguration.class,
                    ContractManagementAutoConfiguration.class,
                    ContractRuntimeAutoConfiguration.class,
                    ContractMessagingAutoConfiguration.class
            ));

    @Test
    void registersManagementGenerationAndSigningRuntimeWhenDependenciesAreAvailable() {
        ContractPdfWorkflowMetrics metrics = mock(ContractPdfWorkflowMetrics.class);
        withAllDependencies(runner)
                .withBean(ContractPdfWorkflowMetrics.class, () -> metrics)
                .run(context -> {
            assertThat(context).hasSingleBean(DocumentModuleContractRenderPort.class);
            assertThat(context).hasSingleBean(FileModuleContractFilePort.class);
            assertThat(context).hasSingleBean(ContractTemplatePreviewFileRetentionContributor.class);
            assertThat(context).hasSingleBean(ContractEsignBindingSubjectResolver.class);
            assertThat(context).hasSingleBean(EsignBindingSubjectResolverPort.class);
            assertThat(context).hasSingleBean(ContractSigningSelectionResolver.class);
            assertThat(context).hasSingleBean(ContractTemplateValidationService.class);
            assertThat(context).hasSingleBean(ContractSigningIdentityApplicationService.class);
            assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
            assertThat(context).hasSingleBean(ContractTemplatePreviewApplicationService.class);
            assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
            assertThat(context).hasSingleBean(ContractApplicationService.class);
            assertThat(context).hasSingleBean(ContractGenerationAttemptFence.class);
            assertThat(context).hasSingleBean(ContractGenerationApplicationService.class);
            assertThat(ReflectionTestUtils.getField(
                    context.getBean(ContractGenerationApplicationService.class), "metrics"))
                    .isSameAs(metrics);
            assertThat(context).hasSingleBean(ContractSigningInstructionFactory.class);
            assertThat(context).hasSingleBean(ContractSigningApplicationService.class);
            assertThat(context).hasSingleBean(ContractGenerateJobHandler.class);
            assertThat(context).hasSingleBean(ContractGenerateFailureHook.class);
            assertThat(context).hasSingleBean(ContractEsignEventListener.class);
        });
    }

    @Test
    void registersLayoutValidatorWithoutPreviewRuntimeDependencies() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
        });
    }

    @Test
    void customLayoutValidatorWins() {
        ContractPdfLayoutValidator custom = new ContractPdfLayoutValidator();
        runner.withBean(ContractPdfLayoutValidator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
                    assertThat(context.getBean(ContractPdfLayoutValidator.class)).isSameAs(custom);
                });
    }

    @Test
    void keepsManagementBeansButOmitsSigningRuntimeWithoutEsignApplicationService() {
        withManagementAndGenerationDependencies(runner).run(context -> {
            assertThat(context).hasSingleBean(ContractSigningIdentityApplicationService.class);
            assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
            assertThat(context).hasSingleBean(ContractTemplatePreviewApplicationService.class);
            assertThat(context).hasSingleBean(ContractGenerationApplicationService.class);
            assertThat(context).doesNotHaveBean(ContractSigningApplicationService.class);
            assertThat(context).doesNotHaveBean(ContractGenerateJobHandler.class);
            assertThat(context).doesNotHaveBean(ContractEsignEventListener.class);
        });
    }

    @Test
    void omitsGenerationRuntimeWhenPdfConversionIsUnavailable() {
        withManagementDependenciesWithoutConversion(runner).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
            assertThat(context).doesNotHaveBean(ContractGenerationApplicationService.class);
            assertThat(context).doesNotHaveBean(ContractGenerateJobHandler.class);
            assertThat(context).doesNotHaveBean(ContractGenerateFailureHook.class);
        });
    }

    @Test
    void missingFileTransactionManagerOmitsFilePreviewAndGenerationRuntime() {
        withManagementDependenciesWithoutFileTransactions(runner)
                .withBean(ContractPdfConversionPort.class, () -> mock(ContractPdfConversionPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(DocumentModuleContractRenderPort.class);
                    assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
                    assertThat(context).doesNotHaveBean(ContractFilePort.class);
                    assertThat(context).doesNotHaveBean(FileModuleContractFilePort.class);
                    assertThat(context).doesNotHaveBean(ContractTemplatePreviewApplicationService.class);
                    assertThat(context).doesNotHaveBean(ContractGenerationApplicationService.class);
                    assertThat(context).doesNotHaveBean(ContractGenerateJobHandler.class);
                });
    }

    @Test
    void customGenerationAndSigningServicesBackOffRuntimeDefaults() {
        ContractGenerationApplicationService customGeneration = mock(
                ContractGenerationApplicationService.class);
        ContractSigningApplicationService customSigning = mock(
                ContractSigningApplicationService.class);

        withAllDependencies(runner)
                .withBean(ContractGenerationApplicationService.class, () -> customGeneration)
                .withBean(ContractSigningApplicationService.class, () -> customSigning)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractGenerationApplicationService.class);
                    assertThat(context.getBean(ContractGenerationApplicationService.class))
                            .isSameAs(customGeneration);
                    assertThat(context).hasSingleBean(ContractSigningApplicationService.class);
                    assertThat(context.getBean(ContractSigningApplicationService.class))
                            .isSameAs(customSigning);
                });
    }

    private static ApplicationContextRunner withAllDependencies(ApplicationContextRunner contextRunner) {
        return withManagementAndGenerationDependencies(contextRunner)
                .withBean(EsignFlowRepository.class, () -> mock(EsignFlowRepository.class))
                .withBean(EsignApplicationService.class, () -> mock(EsignApplicationService.class));
    }

    private static ApplicationContextRunner withManagementAndGenerationDependencies(
            ApplicationContextRunner contextRunner
    ) {
        return withManagementDependenciesWithoutConversion(contextRunner)
                .withBean(ContractPdfConversionPort.class, () -> mock(ContractPdfConversionPort.class));
    }

    private static ApplicationContextRunner withManagementDependenciesWithoutConversion(
            ApplicationContextRunner contextRunner
    ) {
        return withManagementDependenciesWithoutFileTransactions(contextRunner)
                .withBean(PlatformTransactionManager.class, () -> mock(PlatformTransactionManager.class));
    }

    private static ApplicationContextRunner withManagementDependenciesWithoutFileTransactions(
            ApplicationContextRunner contextRunner
    ) {
        return contextRunner
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(EventPublisher.class, () -> mock(EventPublisher.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(FileApplicationService.class, () -> mock(FileApplicationService.class))
                .withBean(FileRepository.class, () -> mock(FileRepository.class))
                .withBean(TemporaryFileLifecycleApplicationService.class,
                        () -> mock(TemporaryFileLifecycleApplicationService.class))
                .withBean(DocumentRenderApplicationService.class,
                        () -> mock(DocumentRenderApplicationService.class))
                .withBean(DocumentPublishedContentReader.class, () -> mock(DocumentPublishedContentReader.class))
                .withBean(io.saasforge.document.application.DocumentTemplateVariableExtractionService.class,
                        () -> mock(io.saasforge.document.application.DocumentTemplateVariableExtractionService.class))
                .withBean(ContractInstanceRepository.class, () -> mock(ContractInstanceRepository.class))
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class,
                        () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractTemplateOptionRepository.class,
                        () -> mock(ContractTemplateOptionRepository.class))
                .withBean(ContractSigningEntityRepository.class,
                        () -> mock(ContractSigningEntityRepository.class))
                .withBean(ContractSignerProfileRepository.class,
                        () -> mock(ContractSignerProfileRepository.class))
                .withBean(ContractSigningAuthorizationRepository.class,
                        () -> mock(ContractSigningAuthorizationRepository.class))
                .withBean(ContractSealProfileRepository.class,
                        () -> mock(ContractSealProfileRepository.class));
    }
}
