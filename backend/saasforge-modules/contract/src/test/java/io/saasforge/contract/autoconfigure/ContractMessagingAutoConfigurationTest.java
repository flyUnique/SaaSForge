package io.saasforge.contract.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.contract.adapter.esign.ContractEsignEventListener;
import io.saasforge.contract.adapter.messaging.ContractGenerateFailureHook;
import io.saasforge.contract.adapter.messaging.ContractGenerateJobHandler;
import io.saasforge.contract.adapter.messaging.ContractTemplatePreviewJobHandler;
import io.saasforge.contract.application.ContractGenerationApplicationService;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractPdfWorkflowMetrics;
import io.saasforge.contract.application.ContractSigningApplicationService;
import io.saasforge.contract.port.ContractDocumentRenderPort;
import io.saasforge.contract.port.ContractFilePort;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateRepository;
import io.saasforge.contract.port.ContractTemplateVersionRepository;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractMessagingAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(
                    ContractRuntimeAutoConfiguration.class,
                    ContractMessagingAutoConfiguration.class
            ));

    @Test
    void registersPreviewHandlerWhenEveryExternalDependencyExists() {
        ContractPdfWorkflowMetrics metrics = mock(ContractPdfWorkflowMetrics.class);
        withPreviewDependencies(runner)
                .withBean(ContractPdfWorkflowMetrics.class, () -> metrics)
                .run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(ContractPdfLayoutValidator.class);
            assertThat(context).hasSingleBean(ContractTemplatePreviewJobHandler.class);
            assertThat(ReflectionTestUtils.getField(
                    context.getBean(ContractTemplatePreviewJobHandler.class), "metrics"))
                    .isSameAs(metrics);
        });
    }

    @Test
    void missingPreviewConversionKeepsExistingMessagingHandlersHealthy() {
        withPreviewDependenciesExceptConversion(runner)
                .withBean(ContractGenerationApplicationService.class,
                        () -> mock(ContractGenerationApplicationService.class))
                .withBean(ContractSigningApplicationService.class,
                        () -> mock(ContractSigningApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ContractTemplatePreviewJobHandler.class);
                    assertThat(context).hasSingleBean(ContractGenerateJobHandler.class);
                    assertThat(context).hasSingleBean(ContractGenerateFailureHook.class);
                    assertThat(context).hasSingleBean(ContractEsignEventListener.class);
                });
    }

    @Test
    void customPreviewHandlerWins() {
        ContractTemplatePreviewJobHandler custom = mock(ContractTemplatePreviewJobHandler.class);
        withPreviewDependencies(runner)
                .withBean(ContractTemplatePreviewJobHandler.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractTemplatePreviewJobHandler.class);
                    assertThat(context.getBean(ContractTemplatePreviewJobHandler.class)).isSameAs(custom);
                });
    }

    private static ApplicationContextRunner withPreviewDependencies(ApplicationContextRunner contextRunner) {
        return withPreviewDependenciesExceptConversion(contextRunner)
                .withBean(ContractPdfConversionPort.class, () -> mock(ContractPdfConversionPort.class));
    }

    private static ApplicationContextRunner withPreviewDependenciesExceptConversion(
            ApplicationContextRunner contextRunner
    ) {
        return contextRunner
                .withBean(ContractTemplateRepository.class, () -> mock(ContractTemplateRepository.class))
                .withBean(ContractTemplateVersionRepository.class,
                        () -> mock(ContractTemplateVersionRepository.class))
                .withBean(ContractDocumentRenderPort.class, () -> mock(ContractDocumentRenderPort.class))
                .withBean(ContractFilePort.class, () -> mock(ContractFilePort.class))
                .withBean(ObjectMapper.class, ObjectMapper::new);
    }
}
