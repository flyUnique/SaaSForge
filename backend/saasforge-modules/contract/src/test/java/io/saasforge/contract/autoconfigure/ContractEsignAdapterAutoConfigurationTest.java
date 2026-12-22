package io.saasforge.contract.autoconfigure;

import io.saasforge.asynctask.core.AsyncJobProgressService;
import io.saasforge.asynctask.port.AsyncJobRepository;
import io.saasforge.contract.adapter.esign.EsignModuleContractPdfConversionPort;
import io.saasforge.contract.application.ContractException;
import io.saasforge.contract.port.ContractPdfConversionPort;
import io.saasforge.esign.adapter.provider.noop.NoopEsignDocumentProviderPort;
import io.saasforge.esign.application.EsignDocumentConversionApplicationService;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.autoconfigure.EsignProviderAutoConfiguration;
import io.saasforge.esign.autoconfigure.EsignRuntimeAutoConfiguration;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.pdf.autoconfigure.PdfRuntimeAutoConfiguration;
import io.saasforge.pdf.port.PdfDocumentInspectionPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

class ContractEsignAdapterAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
            .withConfiguration(AutoConfigurations.of(ContractEsignAdapterAutoConfiguration.class));

    @Test
    void registersOneDefaultPortWhenBothRuntimePrerequisitesExist() {
        runner.withBean(EsignDocumentConversionApplicationService.class,
                        () -> mock(EsignDocumentConversionApplicationService.class))
                .withBean(PdfDocumentInspectionPort.class, () -> mock(PdfDocumentInspectionPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(ContractPdfConversionPort.class);
                    assertThat(context).hasSingleBean(EsignModuleContractPdfConversionPort.class);
                });
    }

    @Test
    void independentAfterRuntimeOrderingConnectsRealPdfNoopEsignAndContractAdapters() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        PdfRuntimeAutoConfiguration.class,
                        EsignProviderAutoConfiguration.class,
                        EsignRuntimeAutoConfiguration.class,
                        ContractEsignAdapterAutoConfiguration.class
                ))
                .withPropertyValues("saasforge.esign.provider=noop")
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PdfDocumentInspectionPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                    assertThat(context.getBean(EsignDocumentProviderPort.class))
                            .isInstanceOf(NoopEsignDocumentProviderPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentConversionApplicationService.class);
                    assertThat(context).hasSingleBean(ContractPdfConversionPort.class);
                    assertThat(context).hasSingleBean(EsignModuleContractPdfConversionPort.class);
                });
    }

    @Test
    void missingEsignOrPdfRuntimeKeepsContextHealthyWithoutConversionPort() {
        runner.withBean(PdfDocumentInspectionPort.class, () -> mock(PdfDocumentInspectionPort.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ContractPdfConversionPort.class);
                });
        runner.withBean(EsignDocumentConversionApplicationService.class,
                        () -> mock(EsignDocumentConversionApplicationService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(ContractPdfConversionPort.class);
                });
    }

    @Test
    void realUnsetEsignAndMissingPdfRuntimeContextsStayHealthyWithoutContractPort() {
        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        PdfRuntimeAutoConfiguration.class,
                        EsignProviderAutoConfiguration.class,
                        EsignRuntimeAutoConfiguration.class,
                        ContractEsignAdapterAutoConfiguration.class
                ))
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(PdfDocumentInspectionPort.class);
                    assertThat(context).doesNotHaveBean(EsignDocumentProviderPort.class);
                    assertThat(context).doesNotHaveBean(EsignDocumentConversionApplicationService.class);
                    assertThat(context).doesNotHaveBean(ContractPdfConversionPort.class);
                });

        new ApplicationContextRunner()
                .withBean(io.saasforge.security.AppContextResolver.class,
                        () -> appId -> new io.saasforge.security.AppContext(appId, "app-" + appId, "App", 0L))
                .withConfiguration(AutoConfigurations.of(
                        EsignProviderAutoConfiguration.class,
                        EsignRuntimeAutoConfiguration.class,
                        ContractEsignAdapterAutoConfiguration.class
                ))
                .withPropertyValues("saasforge.esign.provider=noop")
                .withBean(Clock.class, Clock::systemUTC)
                .withBean(AsyncJobRepository.class, () -> mock(AsyncJobRepository.class))
                .withBean(AsyncJobProgressService.class, () -> mock(AsyncJobProgressService.class))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                    assertThat(context).doesNotHaveBean(PdfDocumentInspectionPort.class);
                    assertThat(context).doesNotHaveBean(EsignDocumentConversionApplicationService.class);
                    assertThat(context).doesNotHaveBean(ContractPdfConversionPort.class);
                });
    }

    @Test
    void customConversionPortWins() {
        ContractPdfConversionPort custom = mock(ContractPdfConversionPort.class);
        runner.withBean(EsignDocumentConversionApplicationService.class,
                        () -> mock(EsignDocumentConversionApplicationService.class))
                .withBean(PdfDocumentInspectionPort.class, () -> mock(PdfDocumentInspectionPort.class))
                .withBean(ContractPdfConversionPort.class, () -> custom)
                .run(context -> {
                    assertThat(context).hasSingleBean(ContractPdfConversionPort.class);
                    assertThat(context.getBean(ContractPdfConversionPort.class)).isSameAs(custom);
                    assertThat(context).doesNotHaveBean(EsignModuleContractPdfConversionPort.class);
                });
    }

    @Test
    void unavailableNoopProviderFailureMapsToStableContractBoundary() {
        EsignDocumentConversionApplicationService service = mock(EsignDocumentConversionApplicationService.class);
        doThrow(EsignException.providerUnavailable()).when(service).convert(any(), any());
        PdfDocumentInspectionPort inspection = mock(PdfDocumentInspectionPort.class);
        EsignModuleContractPdfConversionPort port = new EsignModuleContractPdfConversionPort(service, inspection);

        assertThatThrownBy(() -> port.convert(
                context(),
                91L,
                new ContractPdfConversionPort.SourceDocument("a.docx", "docx/type", new byte[] {1}),
                java.util.List.of()
        )).isInstanceOfSatisfying(ContractException.class,
                error -> assertThat(error.errorCode()).isEqualTo("CONTRACT_PDF_CONVERSION_UNAVAILABLE"));
    }

    @Test
    void declaresIndependentAfterAndBeforeOrderingWithoutUsingExistingAdapterConfiguration() {
        AutoConfiguration annotation = ContractEsignAdapterAutoConfiguration.class
                .getAnnotation(AutoConfiguration.class);

        assertThat(Arrays.asList(annotation.after()))
                .contains(EsignRuntimeAutoConfiguration.class, PdfRuntimeAutoConfiguration.class);
        assertThat(Arrays.asList(annotation.before()))
                .contains(ContractManagementAutoConfiguration.class, ContractRuntimeAutoConfiguration.class);
    }

    private static SecurityContext context() {
        return io.saasforge.security.SecurityContext.systemExecution(new TenantContext(101L, "tenant-101", "ADMIN", "Tenant 101", 0), new AppContext(1L, "platform", "Platform Console", 0), "trace-contract-pdf", "test:ContractEsignAdapterAutoConfigurationTest:execution", Set.of(), List.of());
    }
}
