package io.saasforge.file.autoconfigure;

import static org.assertj.core.api.Assertions.assertThat;

import io.saasforge.file.adapter.storage.minio.MinioObjectStoragePort;
import io.saasforge.file.adapter.storage.tencent.TencentCosObjectStoragePort;
import io.saasforge.file.port.ObjectStoragePort;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class FileStorageAutoConfigurationTest {

    private final ApplicationContextRunner contextRunner =
            new ApplicationContextRunner()
                    .withConfiguration(AutoConfigurations.of(FileStorageAutoConfiguration.class));

    @Test
    void configuresMinioStorageByDefault() {
        contextRunner.run(
                context ->
                        assertThat(context)
                                .hasSingleBean(ObjectStoragePort.class)
                                .getBean(ObjectStoragePort.class)
                                .isInstanceOf(MinioObjectStoragePort.class));
    }

    @Test
    void closesNativeHttpAndDnsResourcesWithTheActualContext() {
        var storage = new java.util.concurrent.atomic.AtomicReference<MinioObjectStoragePort>();
        contextRunner.run(
                context ->
                        storage.set(
                                (MinioObjectStoragePort) context.getBean(ObjectStoragePort.class)));
        var http =
                (okhttp3.OkHttpClient)
                        org.springframework.test.util.ReflectionTestUtils.getField(
                                storage.get(), "nativeReads");
        var dns =
                (io.saasforge.file.adapter.storage.BoundedStorageDns)
                        org.springframework.test.util.ReflectionTestUtils.getField(
                                storage.get(), "nativeDns");
        assertThat(http.dispatcher().executorService().isShutdown()).isTrue();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> dns.lookup("fixture.invalid"))
                .isInstanceOf(java.net.UnknownHostException.class);
    }

    @Test
    void configuresTencentCosStorageWhenSelected() {
        contextRunner
                .withPropertyValues("saasforge.file.storage.provider=tencent-cos")
                .run(context -> {
                    assertThat(context).hasSingleBean(ObjectStoragePort.class).getBean(ObjectStoragePort.class)
                            .isInstanceOf(TencentCosObjectStoragePort.class);
                    var config = context.getBean(com.qcloud.cos.COSClient.class).getClientConfig();
                    assertThat(config.isRedirectsEnabled()).isFalse();
                    assertThat(config.getConnectionTimeout()).isEqualTo(2000);
                    assertThat(config.getConnectionRequestTimeout()).isEqualTo(2000);
                    assertThat(config.getSocketTimeout()).isEqualTo(5000);
                    assertThat(config.getMaxErrorRetry()).isZero();
                    assertThat(config.getHttpProxyIp()).isNull();
                    assertThat(config.getHttpProxyPort()).isZero();
                    assertThat(config.isCheckSSLCertificate()).isTrue();
                    assertThat(config.getHttpProtocol()).isEqualTo(com.qcloud.cos.http.HttpProtocol.https);
                });
    }

    @Test
    void doesNotSelectAProxyFromApplicationSettings() {
        contextRunner.withPropertyValues(
                "saasforge.file.storage.provider=tencent-cos",
                "saasforge.file.storage.tencent-cos.proxy-host=127.0.0.1",
                "saasforge.file.storage.tencent-cos.proxy-port=7888"
        ).run(context -> {
            assertThat(context).hasNotFailed();
            var config = context.getBean(com.qcloud.cos.COSClient.class).getClientConfig();
            assertThat(config.getHttpProxyIp()).isNull();
            assertThat(config.getHttpProxyPort()).isZero();
        });
    }
}
