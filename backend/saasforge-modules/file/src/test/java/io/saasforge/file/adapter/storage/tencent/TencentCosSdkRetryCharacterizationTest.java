package io.saasforge.file.adapter.storage.tencent;

import com.qcloud.cos.COSClient;
import com.qcloud.cos.ClientConfig;
import com.qcloud.cos.auth.BasicCOSCredentials;
import com.qcloud.cos.endpoint.UserSpecifiedEndpointBuilder;
import com.qcloud.cos.exception.CosClientException;
import com.qcloud.cos.http.HttpProtocol;
import com.qcloud.cos.region.Region;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class TencentCosSdkRetryCharacterizationTest {
    @Test
    void sdkMaxErrorRetryDoesNotDisableApacheReplayAfterDeleteResponseLoss(CapturedOutput output) throws Exception {
        var wires = new AtomicInteger();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            wires.incrementAndGet();
            exchange.close();
        });
        server.start();
        var config = new ClientConfig(new Region("ap-hongkong"));
        config.setHttpProtocol(HttpProtocol.http);
        config.setEndpointBuilder(new UserSpecifiedEndpointBuilder("127.0.0.1:" + server.getAddress().getPort(), "unused.invalid"));
        config.setMaxErrorRetry(0);
        config.setChangeEndpointRetry(false);
        config.setRedirectsEnabled(false);
        config.setPrintShutdownStackTrace(false);
        var sdk = new COSClient(new BasicCOSCredentials("synthetic-sdk-id", "synthetic-sdk-secret"), config);
        try {
            assertThatThrownBy(() -> sdk.deleteObject("fixture-1250000000", "exact.txt"))
                    .isInstanceOf(CosClientException.class);
            assertThat(wires).hasValue(4);
            assertThat(output.getAll()).contains("RetryExec");
        } finally {
            sdk.shutdown();
            server.stop(0);
        }
    }
}
