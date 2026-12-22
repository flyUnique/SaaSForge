package io.saasforge.ocr.adapter.provider.local;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.file.adapter.http.HttpFileContentDownloader;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalOcrProviderTest {
    private static final String RESPONSE = """
            {"code":200,"data":{"raw_out":[[[50,40,40,20,0],"synthetic",0.98],[[100,60,40,20,90],"synthetic",0.8]]}}
            """;

    @Test
    void registeredProfileSelectsMultipartWhileLegacyProviderStillUsesBase64() throws Exception {
        try (var fixture = new Fixture(RESPONSE, "image/png", image())) {
            var registry = new io.saasforge.ocr.application.OcrExecutionProfileRegistry(java.util.List.of(
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(11L, "text", "v1", "local",
                            java.util.Map.of("protocol", "MULTIPART"), true)));
            var frozen = registry.freeze(11L, new io.saasforge.ocr.application.OcrProfileSelection("text", "v1"));
            var legacy = request(fixture, OcrRecognitionType.GENERAL_TEXT);
            var provider = provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024);
            var result = provider.recognize(new OcrProviderRequest(legacy.recognitionType(), legacy.fileUrl(), legacy.filename(),
                    legacy.contentType(), legacy.imageWidth(), legacy.imageHeight(), frozen));
            assertThat(fixture.contentType.get()).startsWith("multipart/form-data");
            assertThat(result.nativeEvidence().operation()).isEqualTo("MULTIPART");
            assertThat(result.nativeEvidence().resolve("/data/raw_out/0/1").asText()).isEqualTo("synthetic");
            provider.recognize(legacy);
            assertThat(fixture.contentType.get()).isEqualTo("application/x-www-form-urlencoded");
        }
    }

    @ParameterizedTest
    @EnumSource(LocalOcrProvider.Protocol.class)
    void uploadsDownloadedBytesWithoutLeakingSignedUrlAndNormalizesRotatedBoxes(LocalOcrProvider.Protocol protocol) throws Exception {
        try (var fixture = new Fixture(RESPONSE, "image/png", image())) {
            var result = provider(fixture, protocol, Set.of("127.0.0.1"), true, 1024 * 1024).recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT));
            assertThat(fixture.sourceQuery.get()).isEqualTo("token=a%2Bb");
            assertThat(fixture.ocrBody.get()).doesNotContain("token=", "file_name", "dz_gs_id");
            assertThat(fixture.authorization.get()).isEqualTo("Bearer synthetic-local-key");
            if (protocol == LocalOcrProvider.Protocol.BASE64_FORM) {
                assertThat(fixture.contentType.get()).isEqualTo("application/x-www-form-urlencoded");
                String encoded = fixture.ocrBody.get().split("&")[0].substring(4);
                assertThat(Base64.getDecoder().decode(URLDecoder.decode(encoded, StandardCharsets.UTF_8))).isEqualTo(image());
            } else {
                assertThat(fixture.contentType.get()).startsWith("multipart/form-data; boundary=");
                assertThat(fixture.ocrBody.get()).contains("name=\"file\"; filename=\"input.png\"", "name=\"compress\"\r\n\r\n0");
            }
            assertThat(result.nativeEvidence()).isNotNull();
            assertThat(result.nativeEvidence().adapterCode()).isEqualTo("local");
            assertThat(result.textBlocks()).hasSize(2);
            var blocks = result.layout().pages().getFirst().blocks();
            assertThat(blocks).hasSize(2);
            assertThat(blocks.getFirst().confidence()).isEqualTo(0.98);
            assertThat(blocks.getFirst().region().normalizedPolygon().getFirst()).isEqualTo(new Point(0.15, 0.3));
            assertThat(blocks.get(1).region().pixelPolygon().getFirst().x()).isCloseTo(110, org.assertj.core.data.Offset.offset(0.00001));
            assertThat(blocks.get(1).region().pixelPolygon().getFirst().y()).isCloseTo(40, org.assertj.core.data.Offset.offset(0.00001));
            assertThat(blocks.get(1).providerPath()).isEqualTo("/data/raw_out/1/1");
            assertThat(result.fields()).isEmpty();
            assertThat(result.tables()).isEmpty();
            assertThat(fixture.ocrCalls).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"code\":400,\"code\":200,\"data\":{\"raw_out\":[]}}",
            "{\"code\":200,\"data\":{\"raw_out\":[]}} {}", "{}", "{\"code\":200,\"data\":{}}", "{\"code\":200,\"data\":{\"raw_out\":[[]]}}",
            "{\"code\":200,\"data\":{\"raw_out\":[[[1,2,3,4,0],{},0.9]]}}", "{\"code\":400,\"message\":\"secret-url\"}"})
    void rejectsBadPayloadAndBusinessFailureWithoutExposingRawMessage(String response) throws Exception {
        try (var fixture = new Fixture(response, "image/png", image())) {
            assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT)))
                    .isInstanceOf(ProviderException.class).hasMessageNotContaining("secret-url")
                    .satisfies(failure -> assertThat(((ProviderException) failure).retryable()).isFalse());
        }
    }

    @Test
    void detectsImagesServedWithGenericBinaryMime() throws Exception {
        try (var fixture = new Fixture(RESPONSE, "application/octet-stream", image())) {
            var result = provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT));
            assertThat(result.textBlocks()).hasSize(2);
            assertThat(fixture.ocrCalls).hasValue(1);
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 429, 503})
    void classifiesSourceFailuresBeforeCallingLocalService(int status) throws Exception {
        try (var fixture = new Fixture(RESPONSE, "image/png", image())) {
            fixture.sourceStatus.set(status);
            assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT)))
                    .isInstanceOfSatisfying(ProviderException.class,
                            failure -> assertThat(failure.retryable()).isEqualTo(status == 429 || status >= 500));
            assertThat(fixture.ocrCalls).hasValue(0);
        }
    }

    @Test
    void acceptsEmptyOutputWithoutImplicitProtocolOrProviderRetry() throws Exception {
        try (var fixture = new Fixture("{\"code\":200,\"data\":{\"raw_out\":[]}}", "image/png", image())) {
            var result = provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT));
            assertThat(result.textBlocks()).isEmpty();
            assertThat(fixture.ocrCalls).hasValue(1);
        }
    }

    @Test
    void blocksUnregisteredHostsPrivateSourcesOversizeAndWrongContentBeforeUpload() throws Exception {
        try (var fixture = new Fixture(RESPONSE, "image/png", image())) {
            for (var policy : java.util.List.of(new Object[]{Set.of("other.example.test"), true, 1024L},
                    new Object[]{Set.of("127.0.0.1"), false, 1024L}, new Object[]{Set.of("127.0.0.1"), true, 1L})) {
                @SuppressWarnings("unchecked") Set<String> hosts = (Set<String>) policy[0];
                assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, hosts, (boolean) policy[1], (long) policy[2])
                        .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT))).isInstanceOf(ProviderException.class);
            }
            assertThat(fixture.ocrCalls).hasValue(0);
        }
        try (var fixture = new Fixture(RESPONSE, "image/png", "<html>secret</html>".getBytes(StandardCharsets.UTF_8))) {
            assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024L)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT))).isInstanceOf(ProviderException.class);
            assertThat(fixture.ocrCalls).hasValue(0);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"image/jpeg", "text/html", "application/pdf"})
    void rejectsConcreteHttpMimeConflictsBeforeUpload(String sourceType) throws Exception {
        try (var fixture = new Fixture(RESPONSE, sourceType, image())) {
            assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.GENERAL_TEXT))).isInstanceOf(ProviderException.class);
            assertThat(fixture.ocrCalls).hasValue(0);
        }
    }

    @Test
    void rejectsUnsupportedTypesWithoutDownloading() throws Exception {
        try (var fixture = new Fixture(RESPONSE, "image/png", image())) {
            assertThatThrownBy(() -> provider(fixture, LocalOcrProvider.Protocol.BASE64_FORM, Set.of("127.0.0.1"), true, 1024 * 1024)
                    .recognize(request(fixture, OcrRecognitionType.TABLE))).isInstanceOf(ProviderException.class);
            assertThat(fixture.sourceCalls).hasValue(0);
            assertThat(fixture.ocrCalls).hasValue(0);
        }
    }

    private static LocalOcrProvider provider(Fixture fixture, LocalOcrProvider.Protocol protocol, Set<String> hosts, boolean allowPrivate, long maximum) {
        return new LocalOcrProvider(HttpClient.newHttpClient(), new JsonMapper(), fixture.uri("/tr-run/"), "Bearer synthetic-local-key", protocol,
                Duration.ofSeconds(2), new HttpFileContentDownloader(new HttpFileContentDownloader.Policy(hosts, maximum, Duration.ofSeconds(2), 2, allowPrivate)));
    }
    private static OcrProviderRequest request(Fixture fixture, OcrRecognitionType type) {
        return new OcrProviderRequest(type, fixture.uri("/source?token=a%2Bb"), "synthetic.png", "image/png", 200, 100);
    }
    private static byte[] image() throws Exception {
        var output = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(200, 100, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", output);
        return output.toByteArray();
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicReference<String> ocrBody = new AtomicReference<>(), contentType = new AtomicReference<>(), authorization = new AtomicReference<>(), sourceQuery = new AtomicReference<>();
        final AtomicInteger ocrCalls = new AtomicInteger(), sourceCalls = new AtomicInteger(), sourceStatus = new AtomicInteger(200);
        Fixture(String response, String sourceType, byte[] source) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/source", exchange -> {
                sourceCalls.incrementAndGet(); sourceQuery.set(exchange.getRequestURI().getRawQuery());
                exchange.getResponseHeaders().set("Content-Type", sourceType);
                exchange.sendResponseHeaders(sourceStatus.get(), source.length);
                try (var output = exchange.getResponseBody()) { output.write(source); }
            });
            server.createContext("/tr-run/", exchange -> {
                ocrCalls.incrementAndGet();
                ocrBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
                contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
                authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, bytes.length);
                try (var output = exchange.getResponseBody()) { output.write(bytes); }
            });
            server.start();
        }
        URI uri(String path) { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path); }
        public void close() { server.stop(0); }
    }
}
