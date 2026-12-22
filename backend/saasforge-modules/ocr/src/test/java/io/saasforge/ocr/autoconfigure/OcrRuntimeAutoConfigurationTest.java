package io.saasforge.ocr.autoconfigure;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.port.OcrProvider;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OcrRuntimeAutoConfigurationTest {

    @Test
    void registersSynchronousFacadeWithOnlyAnOcrProvider() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        OcrProviderAutoConfiguration.class,
                        OcrRuntimeAutoConfiguration.class,
                        OcrSynchronousRuntimeAutoConfiguration.class
                ))
                .withPropertyValues("saasforge.ocr.enabled=true")
                .withBean(OcrProvider.class, OcrRuntimeAutoConfigurationTest::provider)
                .run(context -> assertThat(context).hasSingleBean(SynchronousOcrRecognitionService.class));
    }

    @Test
    void doesNotRegisterSynchronousFacadeWhenOcrIsDisabled() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        OcrProviderAutoConfiguration.class,
                        OcrRuntimeAutoConfiguration.class,
                        OcrSynchronousRuntimeAutoConfiguration.class
                ))
                .withBean(OcrProvider.class, OcrRuntimeAutoConfigurationTest::provider)
                .run(context -> assertThat(context).doesNotHaveBean(SynchronousOcrRecognitionService.class));
    }

    @Test
    void registersSynchronousFacadeForTheConfiguredCustomHttpProvider() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(
                        OcrProviderAutoConfiguration.class,
                        OcrRuntimeAutoConfiguration.class,
                        OcrSynchronousRuntimeAutoConfiguration.class
                ))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withPropertyValues(
                        "saasforge.ocr.enabled=true",
                        "saasforge.ocr.provider=custom-http",
                        "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                        "saasforge.ocr.custom-http.base-url=http://127.0.0.1:8080"
                )
                .run(context -> {
                    assertThat(context).hasSingleBean(OcrProviderRegistry.class);
                    assertThat(context.getBean(OcrProviderRegistry.class).select(null).providerCode()).isEqualTo("custom-http");
                    assertThat(context).hasSingleBean(SynchronousOcrRecognitionService.class);
                });
    }

    @Test
    void assemblesApplicationAndWorkerWithConfiguredProviderAndTrustedAppResolver() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OcrProviderAutoConfiguration.class, OcrRuntimeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, LocalTransactions::new)
                .withBean(io.saasforge.security.AppContextResolver.class, () -> appId ->
                        new io.saasforge.security.AppContext(appId, "app-one", "App One", 0L))
                .withBean(io.saasforge.ocr.port.OcrRecognitionRepository.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.ocr.port.OcrRecognitionRepository.class))
                .withBean(io.saasforge.asynctask.core.AsyncJobService.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJobService.class))
                .withBean(io.saasforge.file.application.FileApplicationService.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.file.application.FileApplicationService.class))
                .withPropertyValues("saasforge.ocr.enabled=true", "saasforge.ocr.provider=custom-http",
                        "saasforge.ocr.custom-http.auth-mode=ANONYMOUS",
                        "saasforge.ocr.custom-http.base-url=http://127.0.0.1:8080")
                .run(context -> {
                    assertThat(context).hasSingleBean(io.saasforge.ocr.application.OcrApplicationService.class);
                    assertThat(context).hasSingleBean(io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler.class);
                });
    }

    @Test
    void bindsUrlCredentialKeysWhenAssemblingTheApplicationService() {
        applicationRuntime().withPropertyValues(
                        "saasforge.ocr.url-credentials.active-key-version=v1",
                        "saasforge.ocr.url-credentials.keys-by-version.v1=" + java.util.Base64.getEncoder().encodeToString(new byte[32]))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(io.saasforge.ocr.application.OcrApplicationService.class);
                    assertThat(context.getBean(OcrProperties.class).getUrlCredentials().credentialCipher()).isNotNull();
                });
    }

    @Test
    void rejectsIncompleteUrlCredentialConfigurationDuringRuntimeAssembly() {
        applicationRuntime().withPropertyValues("saasforge.ocr.url-credentials.active-key-version=v1")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class)
                            .hasStackTraceContaining("OCR URL credential keyring");
                });
    }

    @Test
    void assemblesUrlApplicationAndWorkerWithoutAFileService() {
        applicationRuntimeWithoutFiles()
                .withBean(io.saasforge.security.AppContextResolver.class, () -> appId ->
                        new io.saasforge.security.AppContext(appId, "app-one", "App One", 0L))
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(io.saasforge.file.application.FileApplicationService.class);
                    assertThat(context).hasSingleBean(io.saasforge.ocr.application.OcrApplicationService.class);
                    assertThat(context).hasSingleBean(io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler.class);
                    assertThat(context.getBean(io.saasforge.ocr.adapter.asynctask.OcrAsyncJobHandler.class).jobType())
                            .isEqualTo("ocr_recognition");
                });
    }

    private static ApplicationContextRunner applicationRuntime() {
        return applicationRuntimeWithoutFiles()
                .withBean(io.saasforge.file.application.FileApplicationService.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.file.application.FileApplicationService.class));
    }

    private static ApplicationContextRunner applicationRuntimeWithoutFiles() {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(OcrProviderAutoConfiguration.class, OcrRuntimeAutoConfiguration.class))
                .withBean(ObjectMapper.class, ObjectMapper::new)
                .withBean(java.time.Clock.class, java.time.Clock::systemUTC)
                .withBean(org.springframework.transaction.PlatformTransactionManager.class, LocalTransactions::new)
                .withBean(io.saasforge.ocr.port.OcrRecognitionRepository.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.ocr.port.OcrRecognitionRepository.class))
                .withBean(io.saasforge.asynctask.core.AsyncJobService.class,
                        () -> org.mockito.Mockito.mock(io.saasforge.asynctask.core.AsyncJobService.class))
                .withBean(OcrProvider.class, OcrRuntimeAutoConfigurationTest::provider)
                .withPropertyValues("saasforge.ocr.enabled=true");
    }

    private static final class LocalTransactions extends org.springframework.transaction.support.AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object transaction, org.springframework.transaction.TransactionDefinition definition) { }
        @Override protected void doCommit(org.springframework.transaction.support.DefaultTransactionStatus status) { }
        @Override protected void doRollback(org.springframework.transaction.support.DefaultTransactionStatus status) { }
    }

    private static OcrProvider provider() {
        return new OcrProvider() {
            @Override
            public String providerCode() {
                return "test-provider";
            }

            @Override
            public OcrProviderResult recognize(OcrProviderRequest request) {
                return new OcrProviderResult(null, null, List.of(), List.of(), List.of(), List.of());
            }
        };
    }
}
