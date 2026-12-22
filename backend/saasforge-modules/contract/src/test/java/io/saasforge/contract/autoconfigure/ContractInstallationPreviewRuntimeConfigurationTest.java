package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.file.ContractInstallationPreviewExecutionGuard;
import io.saasforge.contract.application.ContractInstallationPreviewExecutor;
import io.saasforge.contract.application.ContractPdfLayoutValidator;
import io.saasforge.contract.application.ContractTemplateInstallationService;
import io.saasforge.contract.application.ContractTemplateValidationService;
import io.saasforge.contract.port.ContractInstallationPreviewFiles;
import io.saasforge.contract.port.ContractInstallationPreviewExecutionAccessPort;
import io.saasforge.contract.port.ContractInstallationPreviewProofRepository;
import io.saasforge.contract.port.ContractInstallationPreviewRepository;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.contract.port.ContractTemplateInstallationRepository;
import io.saasforge.document.application.DocumentInstallationRenderApplicationService;
import io.saasforge.document.application.DocumentTemplateInstallationService;
import io.saasforge.file.application.FileApplicationService;
import io.saasforge.file.port.FileRepository;
import io.saasforge.security.AppContextResolver;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class ContractInstallationPreviewRuntimeConfigurationTest {
    @Test void nativePdfInspectionRemainsAvailableWithoutAnExternalSigningProvider() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractLocalPdfAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractPdfConversionPort.class));
        var qualified=runner.withBean(io.saasforge.pdf.port.PdfDocumentInspectionPort.class,io.saasforge.pdf.adapter.pdf.PdfBoxDocumentInspectionAdapter::new);
        qualified.run(context -> assertThat(context).hasSingleBean(ContractPdfConversionPort.class));
        var external=mock(ContractPdfConversionPort.class);
        qualified.withBean(ContractPdfConversionPort.class,()->external).run(context -> assertThat(context.getBean(ContractPdfConversionPort.class)).isSameAs(external));
    }
    @Test void privateFilePolicyAndWriterRequireNativeRequestProofAndActualFileMechanisms() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPreviewFileAutoConfiguration.class,ContractInstallationPreviewFileWritingAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewExecutionGuard.class));
        var qualified=runner.withBean(ContractInstallationPreviewRepository.class,()->mock(ContractInstallationPreviewRepository.class))
                .withBean(ContractInstallationPreviewProofRepository.class,()->mock(ContractInstallationPreviewProofRepository.class))
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(ContractTemplateInstallationRepository.class,()->mock(ContractTemplateInstallationRepository.class))
                .withBean(ContractTemplateInstallationService.class,()->mock(ContractTemplateInstallationService.class))
                .withBean(FileRepository.class,()->mock(FileRepository.class))
                .withBean(org.springframework.transaction.PlatformTransactionManager.class,()->mock(org.springframework.transaction.PlatformTransactionManager.class));
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewExecutionGuard.class));
        qualified.withBean(ContractInstallationPreviewExecutionAccessPort.class,()->mock(ContractInstallationPreviewExecutionAccessPort.class)).withBean(Clock.class,Clock::systemUTC).withBean(FileApplicationService.class,()->mock(FileApplicationService.class)).run(context -> {
            assertThat(context).hasSingleBean(ContractInstallationPreviewExecutionGuard.class);assertThat(context).hasSingleBean(ContractInstallationPreviewFiles.class);
        });
    }
    @Test void executionCannotRegisterWithoutTargetRendererValidationConversionAndPrivateFiles() {
        var runner=new ApplicationContextRunner().withConfiguration(AutoConfigurations.of(ContractInstallationPreviewExecutionAutoConfiguration.class));
        runner.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewExecutor.class));
        var qualified=runner.withBean(ContractTemplateInstallationService.class,()->mock(ContractTemplateInstallationService.class))
                .withBean(ContractTemplateInstallationRepository.class,()->mock(ContractTemplateInstallationRepository.class))
                .withBean(ContractInstallationPreviewRepository.class,()->mock(ContractInstallationPreviewRepository.class))
                .withBean(ContractInstallationPreviewProofRepository.class,()->mock(ContractInstallationPreviewProofRepository.class))
                .withBean(AsyncJobRepository.class,()->mock(AsyncJobRepository.class))
                .withBean(DocumentTemplateInstallationService.class,()->mock(DocumentTemplateInstallationService.class))
                .withBean(DocumentInstallationRenderApplicationService.class,()->mock(DocumentInstallationRenderApplicationService.class))
                .withBean(ContractTemplateValidationService.class,()->mock(ContractTemplateValidationService.class))
                .withBean(ContractPdfLayoutValidator.class,ContractPdfLayoutValidator::new)
                .withBean(ContractInstallationPreviewFiles.class,()->mock(ContractInstallationPreviewFiles.class))
                .withBean(AppContextResolver.class,()->mock(AppContextResolver.class)).withBean(Clock.class,Clock::systemUTC);
        qualified.run(context -> assertThat(context).doesNotHaveBean(ContractInstallationPreviewExecutor.class));
        qualified.withBean(ContractInstallationPreviewExecutionAccessPort.class,()->mock(ContractInstallationPreviewExecutionAccessPort.class)).withBean(ContractPdfConversionPort.class,()->mock(ContractPdfConversionPort.class))
                .run(context -> assertThat(context).hasSingleBean(ContractInstallationPreviewExecutor.class));
    }
}
