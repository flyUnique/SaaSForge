package io.saasforge.app.context;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.http.CosHttpRequest;
import com.qcloud.cos.http.DefaultCosHttpClient;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.http.HttpResponseHandler;
import com.qcloud.cos.internal.CosServiceResponse;
import com.qcloud.cos.model.GetObjectMetadataRequest;
import com.qcloud.cos.region.Region;
import io.saasforge.file.adapter.storage.tencent.TencentCosObjectStoragePort;
import io.saasforge.file.autoconfigure.FileStorageAutoConfiguration;
import io.saasforge.file.port.ObjectStoragePort;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Configuration;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.SocketException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Loads the application's real YAML/environment mapping, storage auto-configuration and logging. */
@SpringBootTest(
        classes = TencentCosStorageContextSmokeTest.StorageConfiguration.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {
                "spring.config.location=file:src/main/resources/application.yml",
                "FILE_STORAGE_PROVIDER=tencent-cos",
                "FILE_STORAGE_ACCESS_KEY=fixture-access",
                "FILE_STORAGE_SECRET_KEY=fixture-secret",
                "FILE_STORAGE_BUCKET=fixture-bucket",
                "FILE_STORAGE_TENCENT_COS_PROXY_HOST=127.0.0.1",
                "FILE_STORAGE_TENCENT_COS_PROXY_PORT=7888"
        }
)
class TencentCosStorageContextSmokeTest {

    @Autowired
    private ApplicationContext context;

    @Test
    void applicationEnvironmentAssemblesCosStorageWithTlsAndNoApplicationProxy() {
        assertThat(context.getBean(ObjectStoragePort.class)).isInstanceOf(TencentCosObjectStoragePort.class);
        ClientConfig config = context.getBean(COSClient.class).getClientConfig();
        assertThat(config.getHttpProxyIp()).isNull();
        assertThat(config.getHttpProxyPort()).isZero();
        assertThat(config.isCheckSSLCertificate()).isTrue();
        assertThat(config.getHttpProtocol()).isEqualTo(HttpProtocol.https);
        assertThat(config.getMaxErrorRetry()).isZero();
        assertThat(config.isRedirectsEnabled()).isFalse();
    }

    @Test
    @SuppressWarnings("unchecked")
    void controlledLocalSdkFailureCannotLogAuthorizationHeaders() throws Exception {
        Logger sdkLogger = (Logger) LoggerFactory.getLogger(DefaultCosHttpClient.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        boolean originalAdditivity = sdkLogger.isAdditive();
        sdkLogger.setAdditive(false);
        sdkLogger.addAppender(events);
        try (ServerSocket localProxy = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"));
             var worker = Executors.newSingleThreadExecutor()) {
            localProxy.setSoTimeout(5000);
            AtomicInteger connections = new AtomicInteger();
            var droppedConnection = worker.submit(() -> {
                while (!localProxy.isClosed()) {
                    try (var connection = localProxy.accept()) {
                        // Fail every local handshake, including HTTP library retries, without any external connection.
                        assertThat(connection.getInetAddress().isLoopbackAddress()).isTrue();
                        connections.incrementAndGet();
                    } catch (SocketException failure) {
                        if (!localProxy.isClosed()) {
                            throw failure;
                        }
                    }
                }
                return connections.get();
            });
            ClientConfig config = new ClientConfig(new Region("ap-hongkong"));
            config.setHttpProxyIp("127.0.0.1");
            config.setHttpProxyPort(localProxy.getLocalPort());
            config.setConnectionTimeout(1000);
            config.setSocketTimeout(1000);
            config.setMaxErrorRetry(0);
            config.setPrintShutdownStackTrace(false);
            DefaultCosHttpClient http = new DefaultCosHttpClient(config);
            try {
                CosHttpRequest<GetObjectMetadataRequest> request = new CosHttpRequest<>(
                        new GetObjectMetadataRequest("fixture-bucket", "fixture.txt"));
                request.setEndpoint("cos.fixture.invalid");
                request.setProtocol(HttpProtocol.https);
                request.setHttpMethod(HttpMethodName.HEAD);
                request.setResourcePath("/fixture.txt");
                request.addHeader("Authorization", "fixture-no-credential");
                HttpResponseHandler<CosServiceResponse<Void>> handler = mock(HttpResponseHandler.class);

                assertThatThrownBy(() -> http.exeute(request, handler)).isInstanceOf(CosClientException.class);
                localProxy.close();
                assertThat(droppedConnection.get(5, TimeUnit.SECONDS)).isPositive();
                assertThat(request.getExceptionsLogDetails()).isNotEmpty();
                assertThat(events.list.stream().anyMatch(event ->
                        event.getFormattedMessage().contains("fixture-no-credential")))
                        .as("SDK failure logs must not emit request authentication headers")
                        .isFalse();
                assertThat(LoggerFactory.getLogger(TencentCosObjectStoragePort.class).isErrorEnabled()).isTrue();
            } finally {
                http.shutdown();
            }
        } finally {
            sdkLogger.detachAppender(events);
            sdkLogger.setAdditive(originalAdditivity);
            events.stop();
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(FileStorageAutoConfiguration.class)
    static class StorageConfiguration {
    }
}
