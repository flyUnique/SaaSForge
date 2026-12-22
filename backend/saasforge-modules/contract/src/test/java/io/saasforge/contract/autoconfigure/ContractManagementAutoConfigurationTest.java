package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.asynctask.core.AsyncJobControlService;
import io.saasforge.asynctask.core.AsyncJobService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.metrics.MicrometerContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractTemplateApplicationService;
import io.saasforge.contract.application.ContractTemplatePreviewApplicationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractInstanceRepository;
import io.saasforge.contract.port.ContractSealProfileRepository;
import io.saasforge.contract.port.ContractSignerProfileRepository;
import io.saasforge.contract.port.ContractSigningAuthorizationRepository;
import io.saasforge.contract.port.ContractSigningEntityRepository;
import io.saasforge.contract.port.ContractTemplateOptionRepository;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import io.saasforge.document.application.DocumentPublishedContentReader;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Clock;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractManagementAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ContractTemplateValidationAutoConfiguration.class,ContractManagementAutoConfiguration.class));

    @Test
    void assemblesTemplateManagementWithoutCentralAudit() {
        withTemplateManagementDependencies(runner).run(context -> assertThat(context).hasNotFailed().hasSingleBean(ContractTemplateApplicationService.class));
    }

    @Test
    void registersNoopPdfWorkflowMetricsWhenMeterRegistryIsAbsent() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractPdfWorkflowMetrics.class);
            assertThat(context.getBean(ContractPdfWorkflowMetrics.class))
                    .isSameAs(ContractPdfWorkflowMetrics.noop());
        });
    }

    @Test
    void registersMicrometerPdfWorkflowMetricsWhenMeterRegistryExistsAndBacksOffToCustom() {
        ContractPdfWorkflowMetrics custom = mock(ContractPdfWorkflowMetrics.class);
        runner.withBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfWorkflowMetrics.class);
                    assertThat(context.getBean(ContractPdfWorkflowMetrics.class))
                            .isInstanceOf(MicrometerContractPdfWorkflowMetrics.class);
                });
        runner.withBean(ContractPdfWorkflowMetrics.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfWorkflowMetrics.class);
                    assertThat(context.getBean(ContractPdfWorkflowMetrics.class)).isSameAs(custom);
                });
    }

    @Test
    void completePreviewDependenciesRegisterTheAsynchronousServiceConstructor() {
        withBasePreviewDependencies(runner)
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(ContractFilePort.class, () -> mock(ContractFilePort.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractTemplatePreviewApplicationService.class);
                    ContractTemplatePreviewApplicationService service =
                            context.getBean(ContractTemplatePreviewApplicationService.class);
                    assertThat(ReflectionTestUtils.getField(service, "jobService")).isNotNull();
                    assertThat(ReflectionTestUtils.getField(service, "jobRepository")).isNotNull();
                    assertThat(ReflectionTestUtils.getField(service, "filePort")).isNotNull();
                });
    }

    @Test
    void missingAsynchronousPrerequisiteDoesNotRegisterPreviewService() {
        withBasePreviewDependencies(runner)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ContractTemplatePreviewApplicationService.class);
                });
    }

    @Test
    void customPreviewServiceWinsInBothModes() {
        ContractTemplatePreviewApplicationService custom = mock(ContractTemplatePreviewApplicationService.class);
        withBasePreviewDependencies(runner)
                .withBean(ContractTemplatePreviewApplicationService.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractTemplatePreviewApplicationService.class);
                    assertThat(context.getBean(ContractTemplatePreviewApplicationService.class)).isSameAs(custom);
                });
    }

    @Test
    void templateManagementRegistersWithoutRenderOrAsyncDependencies() {
        withAuditedTemplateManagementDependencies(runner)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
                    assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
                    ContractTemplateApplicationService service =
                            context.getBean(ContractTemplateApplicationService.class);
                    assertThat(ReflectionTestUtils.getField(service, "previewService")).isNull();
                    assertThat(ReflectionTestUtils.getField(service, "layoutValidator"))
                            .isSameAs(context.getBean(ContractPdfLayoutValidator.class));
                });
    }

    @Test
    void completePreviewDependenciesAreInjectedIntoTemplateManagement() {
        withAuditedTemplateManagementDependencies(runner)
                .withBean(ContractDocumentRenderPort.class, () -> mock(ContractDocumentRenderPort.class))
                .withBean(AsyncJobService.class, () -> mock(AsyncJobService.class))
                .withBean(AsyncJobControlService.class, () -> mock(AsyncJobControlService.class))
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(ContractFilePort.class, () -> mock(ContractFilePort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractTemplatePreviewApplicationService.class);
                    ContractTemplateApplicationService service =
                            context.getBean(ContractTemplateApplicationService.class);
                    assertThat(ReflectionTestUtils.getField(service, "previewService"))
                            .isSameAs(context.getBean(ContractTemplatePreviewApplicationService.class));
                });
    }

    @Test
    void managementAndRuntimeBackOffToOneCustomLayoutValidator() {
        ContractPdfLayoutValidator custom = new ContractPdfLayoutValidator();
        withAuditedTemplateManagementDependencies(new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        ContractTemplateValidationAutoConfiguration.class,
                        ContractManagementAutoConfiguration.class,
                        ContractRuntimeAutoConfiguration.class
                )))
                .withBean(ContractPdfLayoutValidator.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
                    assertThat(context.getBean(ContractPdfLayoutValidator.class)).isSameAs(custom);
                });
    }

    @Test
    void managementAndRuntimeRegisterExactlyOneDefaultLayoutValidator() {
        withAuditedTemplateManagementDependencies(new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        ContractTemplateValidationAutoConfiguration.class,
                        ContractManagementAutoConfiguration.class,
                        ContractRuntimeAutoConfiguration.class
                )))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
                    assertThat(context).hasSingleBean(ContractTemplateApplicationService.class);
                });
    }

    private static ApplicationContextRunner withBasePreviewDependencies(ApplicationContextRunner contextRunner) {
        return contextRunner
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class,
                        () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractDocumentRenderPort.class, () -> mock(ContractDocumentRenderPort.class));
    }

    private static ApplicationContextRunner withAuditedTemplateManagementDependencies(ApplicationContextRunner source) {
        return withTemplateManagementDependencies(source);
    }

    private static ApplicationContextRunner withTemplateManagementDependencies(
            ApplicationContextRunner contextRunner
    ) {
        return contextRunner
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class,
                        () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractTemplateOptionRepository.class,
                        () -> mock(ContractTemplateOptionRepository.class))
                .withBean(ContractInstanceRepository.class, () -> mock(ContractInstanceRepository.class))
                .withBean(DocumentPublishedContentReader.class, () -> mock(DocumentPublishedContentReader.class))
                .withBean(io.saasforge.document.application.DocumentTemplateVariableExtractionService.class,
                        () -> mock(io.saasforge.document.application.DocumentTemplateVariableExtractionService.class))
                .withBean(ContractSigningEntityRepository.class,
                        () -> mock(ContractSigningEntityRepository.class))
                .withBean(ContractSignerProfileRepository.class,
                        () -> mock(ContractSignerProfileRepository.class))
                .withBean(ContractSigningAuthorizationRepository.class,
                        () -> mock(ContractSigningAuthorizationRepository.class))
                .withBean(ContractSealProfileRepository.class,
                        () -> mock(ContractSealProfileRepository.class))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }
}
