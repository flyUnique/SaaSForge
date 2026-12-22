package io.saasforge.esign.autoconfigure;

import io.saasforge.esign.adapter.provider.esignbao.EsignbaoProperties;
import io.saasforge.esign.application.EsignException;
import io.saasforge.esign.port.EsignDocumentProviderPort;
import io.saasforge.esign.port.EsignProviderPort;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class EsignProviderAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(EsignProviderAutoConfiguration.class));

    @Test
    void registersEsignbaoProviderWhenProviderAndRequiredPropertiesAreConfigured() {
        runner.withPropertyValues(
                "saasforge.esign.provider=esignbao",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id=test-app",
                "saasforge.esign.esignbao.app-secret=test-secret",
                "saasforge.esign.esignbao.callback-secret=test-callback-secret",
                "saasforge.esign.esignbao.allowed-download-hosts[0]=cdn.esign.test",
                "saasforge.esign.esignbao.allowed-upload-hosts[0]=upload.esign.test",
                "saasforge.esign.esignbao.tls-handshake-timeout=3s",
                "saasforge.esign.esignbao.max-download-bytes=4096"
        ).run(context -> {
            assertThat(context).hasSingleBean(EsignProviderPort.class);
            assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
            assertThat(context.getBean(EsignProviderPort.class))
                    .isSameAs(context.getBean(EsignDocumentProviderPort.class));
            assertThat(context.getBean(EsignbaoProperties.class).allowedDownloadHosts())
                    .containsExactly("cdn.esign.test");
            assertThat(context.getBean(EsignbaoProperties.class).allowedUploadHosts())
                    .containsExactly("upload.esign.test");
            assertThat(context.getBean(EsignbaoProperties.class).tlsHandshakeTimeout())
                    .isEqualTo(java.time.Duration.ofSeconds(3));
            assertThat(context.getBean(EsignbaoProperties.class).maxDownloadBytes()).isEqualTo(4096);
        });
    }

    @Test
    void doesNotRegisterEsignbaoProviderWhenRequiredPropertiesAreBlank() {
        runner.withPropertyValues(
                "saasforge.esign.provider=esignbao",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id= ",
                "saasforge.esign.esignbao.app-secret=test-secret",
                "saasforge.esign.esignbao.callback-secret=test-callback-secret"
        ).run(context -> assertThat(context).doesNotHaveBean(EsignProviderPort.class));
    }

    @Test
    void doesNotRegisterEsignbaoProviderForAnotherProviderValue() {
        runner.withPropertyValues(
                "saasforge.esign.provider=another-provider",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id=test-app",
                "saasforge.esign.esignbao.app-secret=test-secret",
                "saasforge.esign.esignbao.callback-secret=test-callback-secret"
        ).run(context -> assertThat(context).doesNotHaveBean(EsignProviderPort.class));
    }

    @Test
    void registersEsignbaoProviderWithoutObsoleteCallbackSecret() {
        runner.withPropertyValues(
                "saasforge.esign.provider=esignbao",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id=test-app",
                "saasforge.esign.esignbao.app-secret=test-secret"
        ).run(context -> assertThat(context).hasSingleBean(EsignProviderPort.class));
    }

    @Test
    void registersNoopProviderForLocalContractSigningTests() {
        runner.withPropertyValues("saasforge.esign.provider=noop")
                .run(context -> {
                    assertThat(context).hasSingleBean(EsignProviderPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                    org.assertj.core.api.Assertions.assertThatThrownBy(() -> context
                                    .getBean(EsignDocumentProviderPort.class)
                                    .upload(new EsignDocumentProviderPort.ProviderDocumentUpload(
                                            1L, "x.pdf", "application/pdf", new byte[] {1}, false)))
                            .isInstanceOfSatisfying(EsignException.class,
                                    error -> assertThat(error.errorCode()).isEqualTo("ESIGN_PROVIDER_UNAVAILABLE"));
                });
    }

    @Test
    void customSigningProviderStillGetsDefaultDocumentProvider() {
        EsignProviderPort customSigning = mock(EsignProviderPort.class);
        configuredRunner()
                .withBean(EsignProviderPort.class, () -> customSigning)
                .run(context -> {
                    assertThat(context).hasSingleBean(EsignProviderPort.class);
                    assertThat(context.getBean(EsignProviderPort.class)).isSameAs(customSigning);
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                });
    }

    @Test
    void customDocumentProviderStillGetsDefaultSigningProvider() {
        EsignDocumentProviderPort customDocument = mock(EsignDocumentProviderPort.class);
        configuredRunner()
                .withBean(EsignDocumentProviderPort.class, () -> customDocument)
                .run(context -> {
                    assertThat(context).hasSingleBean(EsignProviderPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                    assertThat(context.getBean(EsignDocumentProviderPort.class)).isSameAs(customDocument);
                });
    }

    @Test
    void customSigningAndDocumentProvidersAreBothPreserved() {
        EsignProviderPort customSigning = mock(EsignProviderPort.class);
        EsignDocumentProviderPort customDocument = mock(EsignDocumentProviderPort.class);
        configuredRunner()
                .withBean(EsignProviderPort.class, () -> customSigning)
                .withBean(EsignDocumentProviderPort.class, () -> customDocument)
                .run(context -> {
                    assertThat(context).hasSingleBean(EsignProviderPort.class);
                    assertThat(context).hasSingleBean(EsignDocumentProviderPort.class);
                    assertThat(context.getBean(EsignProviderPort.class)).isSameAs(customSigning);
                    assertThat(context.getBean(EsignDocumentProviderPort.class)).isSameAs(customDocument);
                });
    }

    private ApplicationContextRunner configuredRunner() {
        return runner.withPropertyValues(
                "saasforge.esign.provider=esignbao",
                "saasforge.esign.esignbao.base-url=https://esignbao.test",
                "saasforge.esign.esignbao.app-id=test-app",
                "saasforge.esign.esignbao.app-secret=test-secret"
        );
    }
}
