package io.saasforge.app.context;

import io.saasforge.file.application.FileProperties;
import io.saasforge.file.autoconfigure.FileStorageAutoConfiguration;
import io.saasforge.file.port.ObjectStoragePort;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.FileSystemResource;

import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class MinioBoundedReadEnvironmentContractTest {

    @ParameterizedTest
    @ValueSource(strings = {"us-east-1", "custom-region"})
    void applicationEnvironmentConfiguresRegionForRealBoundedMinioRead(String region) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> range = new AtomicReference<>();
        server.createContext("/fixture-bucket/page.png", exchange -> {
            query.set(URLDecoder.decode(exchange.getRequestURI().getRawQuery(), StandardCharsets.UTF_8));
            range.set(exchange.getRequestHeaders().getFirst("Range"));
            exchange.getResponseHeaders().set("Content-Type", "image/png");
            exchange.sendResponseHeaders(206, 4);
            try (var body = exchange.getResponseBody()) {
                body.write(new byte[]{1, 2, 3, 4});
            }
        });
        server.start();
        try {
            var yaml = new YamlPropertySourceLoader().load("application",
                    new FileSystemResource(Path.of("src/main/resources/application.yml")));
            new ApplicationContextRunner()
                    .withInitializer(context -> yaml.forEach(source -> context.getEnvironment().getPropertySources().addLast(source)))
                    .withConfiguration(AutoConfigurations.of(FileStorageAutoConfiguration.class))
                    .withPropertyValues(
                            "FILE_STORAGE_PROVIDER=minio",
                            "FILE_STORAGE_ENDPOINT=http://127.0.0.1:" + server.getAddress().getPort(),
                            "FILE_STORAGE_REGION=ap-hongkong",
                            "FILE_STORAGE_MINIO_REGION=" + region,
                            "FILE_STORAGE_BUCKET=fixture-bucket",
                            "FILE_STORAGE_ACCESS_KEY=fixture-access",
                            "FILE_STORAGE_SECRET_KEY=fixture-secret-key")
                    .run(context -> {
                        assertThat(context).hasNotFailed();
                        var storage = context.getBean(FileProperties.class).getStorage();
                        assertThat(storage.getRegion()).isEqualTo("ap-hongkong");
                        assertThat(storage.getMinioRegion()).isEqualTo(region);
                        assertThat(context.getBean(ObjectStoragePort.class).getObjectBounded("page.png", 4).content())
                                .containsExactly((byte) 1, (byte) 2, (byte) 3, (byte) 4);
                        assertThat(range.get()).isEqualTo("bytes=0-4");
                        assertThat(query.get()).contains("/" + region + "/s3/aws4_request");
                    });
        } finally {
            server.stop(0);
        }
    }
}
