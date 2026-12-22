package io.saasforge.fileparsing.adapter.region;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.fileparsing.adapter.capability.OcrParsingTestFixture;
import io.saasforge.fileparsing.core.region.FileParseNormalizedRectangle;
import io.saasforge.fileparsing.core.region.FileParseRegion;
import io.saasforge.fileparsing.core.region.FileParseRegionDetectorRegistry;
import io.saasforge.fileparsing.core.stage.FileParseStageCode;
import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;
import io.saasforge.fileparsing.port.FileParseArtifactPort;
import io.saasforge.fileparsing.port.FileParseRegionDetectionCommand;
import io.saasforge.fileparsing.port.FileParseRegionDetector;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpAndChainFileParseRegionDetectorTest {
    private static final String RESPONSE = "{\"version\":1,\"coordinateSpace\":\"INPUT_IMAGE\",\"width\":100,\"height\":200,\"regions\":[{\"code\":\"r1\",\"x\":10,\"y\":20,\"width\":50,\"height\":60,\"confidence\":0.9}]}";

    @Test void postsCanonicalPageStoresScopedNativeResponseWithoutCredentials() throws Exception {
        var fixture = new OcrParsingTestFixture();
        var calls = new AtomicInteger();
        try (var server = server(200, RESPONSE, calls, exchange -> {
            assertThat(exchange.getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer fixture-secret");
            var body = fixture.mapper.readTree(exchange.getRequestBody().readAllBytes());
            assertThat(body.path("width").asInt()).isEqualTo(100);
            assertThat(body.path("height").asInt()).isEqualTo(200);
            assertThat(body.path("imageBase64").asString()).isNotBlank();
            assertThat(body.path("sourceArtifactId").asString()).isEqualTo("100");
        })) {
            var detector = http(fixture, server, 1L, 4096, Duration.ofSeconds(2));
            var regions = detector.detect(command(fixture, Map.of("serviceCode", "fixture", "serviceVersion", "1")));
            assertThat(regions).hasSize(1);
            assertThat(regions.getFirst().rectangle().x()).isEqualTo(.1);
            assertThat(calls.get()).isEqualTo(1);
            assertThat(fixture.stored).hasSize(1);
            var evidence = fixture.mapper.readTree(fixture.stored.getFirst().bytes());
            assertThat(evidence.path("nativeResponse").path("regions").get(0).path("confidence").asDouble()).isEqualTo(.9);
            assertThat(evidence.toString()).doesNotContain("fixture-secret", "http://");
            assertThat(fixture.artifacts.getLast().restricted()).isTrue();
            assertThat(fixture.relations).hasSize(1);
        }
    }

    @Test void servicePixelEdgesRemainExactAfterCanonicalNormalization() throws Exception {
        try (var server = server(200, RESPONSE.replace("\"y\":20", "\"y\":58"), new AtomicInteger(), null)) {
            var fixture = new OcrParsingTestFixture();
            var regions = http(fixture, server, 1L, 4096, Duration.ofSeconds(1)).detect(command(fixture,
                    Map.of("serviceCode", "fixture", "serviceVersion", "1")));
            assertThat(regions.getFirst().rectangle().toPixels(100, 200).y()).isEqualTo(58);
            assertThat(regions.getFirst().rectangle().toPixels(100, 200).height()).isEqualTo(60);
        }
    }

    @Test void serviceSelectionCannotCrossAppsOrAcceptEndpointOverride() throws Exception {
        var calls = new AtomicInteger();
        try (var server = server(200, RESPONSE, calls, null)) {
            var fixture = new OcrParsingTestFixture();
            var detector = http(fixture, server, 2L, 4096, Duration.ofSeconds(1));
            assertThatThrownBy(() -> detector.detect(command(fixture, Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> detector.detect(command(fixture, Map.of("serviceCode", "fixture", "serviceVersion", "1", "endpoint", "http://bad"))))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(calls.get()).isZero();
            assertThat(fixture.stored).isEmpty();
        }
    }

    @Test void rejectsWrongDimensionsSpaceInvalidBoundsDuplicateIdsAndUnrecognizedPayload() throws Exception {
        for (var body : List.of(RESPONSE.replace("INPUT_IMAGE", "DESKEWED_IMAGE"), RESPONSE.replace("\"version\":1", "\"version\":4294967297"), RESPONSE + "{}", RESPONSE.replace("\"height\":200", "\"height\":201"),
                RESPONSE.replace("\"x\":10", "\"x\":-1"), RESPONSE.replace("\"width\":50", "\"width\":500"),
                RESPONSE.replace("\"confidence\":0.9", "\"confidence\":2"), "not-json",
                RESPONSE.replace("\"version\":1", "\"version\":1,\"secret\":\"fixture-secret\""),
                RESPONSE.replace("}]}", "},{\"code\":\"r1\",\"x\":1,\"y\":1,\"width\":2,\"height\":2}]}"))) {
            try (var server = server(200, body, new AtomicInteger(), null)) {
                var fixture = new OcrParsingTestFixture();
                assertThatThrownBy(() -> http(fixture, server, 1L, 4096, Duration.ofSeconds(1)).detect(command(fixture,
                        Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                        .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_REGION_SERVICE_PROTOCOL_INVALID");
                assertThat(fixture.stored).isEmpty();
            }
        }
    }

    @Test void authenticationRedirectOversizeAndTimeoutAreSafeAndNeverPersistBodies() throws Exception {
        for (int status : List.of(401, 302, 200)) {
            try (var server = server(status, "fixture-secret".repeat(500), new AtomicInteger(), null)) {
                var fixture = new OcrParsingTestFixture();
                assertThatThrownBy(() -> http(fixture, server, 1L, 256, Duration.ofSeconds(1)).detect(command(fixture,
                        Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                        .isInstanceOf(FileParseStageExecutionException.class).satisfies(failure -> {
                            assertThat(failure.getMessage()).doesNotContain("fixture-secret", "http://");
                            assertThat(failure.getCause()).isNull();
                        });
                assertThat(fixture.stored).isEmpty();
            }
        }
        try (var server = server(200, RESPONSE, new AtomicInteger(), exchange -> {
            try { Thread.sleep(300); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        })) {
            var fixture = new OcrParsingTestFixture();
            assertThatThrownBy(() -> http(fixture, server, 1L, 4096, Duration.ofMillis(50)).detect(command(fixture,
                    Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                    .isInstanceOf(FileParseStageExecutionException.class).hasMessage("FILE_PARSE_REGION_SERVICE_UNAVAILABLE");
        }
    }

    @Test void oversizedAuthenticationErrorRemainsNonRetryableAuthorizationFailure() throws Exception {
        try (var server = server(401, "fixture-secret".repeat(1000), new AtomicInteger(), null)) {
            var fixture = new OcrParsingTestFixture();
            assertThatThrownBy(() -> http(fixture, server, 1L, 256, Duration.ofSeconds(1)).detect(command(fixture,
                    Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                    .isInstanceOfSatisfying(FileParseStageExecutionException.class, failure -> {
                        assertThat(failure).hasMessage("FILE_PARSE_REGION_SERVICE_AUTHORIZATION_FAILED");
                        assertThat(failure.retryable()).isFalse();
                        assertThat(failure.getCause()).isNull();
                    });
        }
    }

    @Test void requestTimeoutAlsoBoundsSlowResponseBody() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/detect", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, RESPONSE.length());
            try {
                Thread.sleep(300);
                exchange.getResponseBody().write(RESPONSE.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            finally { exchange.close(); }
        });
        server.start();
        try (var wrapper = new Server(server)) {
            var fixture = new OcrParsingTestFixture();
            assertThatThrownBy(() -> http(fixture, wrapper, 1L, 4096, Duration.ofMillis(50)).detect(command(fixture,
                    Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                    .hasMessage("FILE_PARSE_REGION_SERVICE_UNAVAILABLE");
            assertThat(fixture.stored).isEmpty();
        }
    }

    @Test void responseMustContainExactlyOneJsonDocument() throws Exception {
        try (var server = server(200, RESPONSE + "{}", new AtomicInteger(), null)) {
            var fixture = new OcrParsingTestFixture();
            assertThatThrownBy(() -> http(fixture, server, 1L, 4096, Duration.ofSeconds(1)).detect(command(fixture,
                    Map.of("serviceCode", "fixture", "serviceVersion", "1"))))
                    .hasMessage("FILE_PARSE_REGION_SERVICE_PROTOCOL_INVALID");
            assertThat(fixture.stored).isEmpty();
        }
    }

    @Test void exactRegistrationWorksForSecondAppAndEvidenceRetainsItsScope() throws Exception {
        var fixture = new OcrParsingTestFixture();
        try (var server = server(200, RESPONSE, new AtomicInteger(), null)) {
            var context = new io.saasforge.fileparsing.core.stage.FileParseProcessorContext(7L, 2L, 301L,
                    FileParseStageCode.PREPROCESS, Map.of(), Map.of(), fixture.workspace, fixture.writer, 701L);
            var command = new FileParseRegionDetectionCommand(context, OcrParsingTestFixture.page(100L, 2L, 0, 100, 200, Map.of()),
                    AutomaticFileParseRegionDetectorsTest.image(), Map.of("serviceCode", "fixture", "serviceVersion", "1"));
            assertThat(http(fixture, server, 2L, 4096, Duration.ofSeconds(1)).detect(command)).hasSize(1);
            assertThat(fixture.stored.getFirst().sourceAppId()).isEqualTo(2L);
            assertThat(fixture.relations.getFirst().sourceAppId()).isEqualTo(2L);
        }
    }

    @Test void chainOnlyFallsBackOnSuccessfulLowQualityAndPersistsSelection() throws Exception {
        var fixture = new OcrParsingTestFixture();
        var calls = new AtomicInteger();
        var first = fixed("first", List.of());
        var second = new FileParseRegionDetector() {
            @Override public String detectorCode() { return "second"; }
            @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) {
                calls.incrementAndGet(); return List.of(new FileParseRegion("whole", new FileParseNormalizedRectangle(0, 0, 1, 1)));
            }
        };
        var registry = new FileParseRegionDetectorRegistry(List.of(first, second));
        var chain = chain(fixture, registry);
        assertThat(chain.detect(command(fixture, Map.of("steps", List.of(Map.of("detectorCode", "first"),
                Map.of("detectorCode", "second")), "minimumRegions", 1, "minimumCoverage", .8)))).hasSize(1);
        assertThat(calls.get()).isEqualTo(1);
        assertThat(fixture.mapper.readTree(fixture.stored.getFirst().bytes()).path("selectedDetectorCode").asString()).isEqualTo("second");
        var failure = new FileParseRegionDetector() {
            @Override public String detectorCode() { return "broken"; }
            @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) { throw new IllegalArgumentException("protocol"); }
        };
        var broken = chain(fixture, new FileParseRegionDetectorRegistry(List.of(failure, second)));
        assertThatThrownBy(() -> broken.detect(command(fixture, Map.of("steps", List.of(Map.of("detectorCode", "broken"),
                Map.of("detectorCode", "second")))))).hasMessage("protocol");
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test void chainRejectsRecursionAndOverlappingProposalsBeforeFallback() throws Exception {
        var fixture = new OcrParsingTestFixture();
        var overlapping = fixed("overlap", List.of(new FileParseRegion("a", new FileParseNormalizedRectangle(0, 0, 1, 1)),
                new FileParseRegion("b", new FileParseNormalizedRectangle(0, 0, .5, .5))));
        var chain = chain(fixture, new FileParseRegionDetectorRegistry(List.of(overlapping)));
        for (var steps : List.of(List.of(Map.of("detectorCode", "strategy.chain")), List.of(Map.of("detectorCode", "overlap")))) {
            assertThatThrownBy(() -> chain.detect(command(fixture, Map.of("steps", steps)))).isInstanceOf(IllegalArgumentException.class);
        }
    }

    private static FileParseRegionDetector fixed(String code, List<FileParseRegion> regions) {
        return new FileParseRegionDetector() {
            @Override public String detectorCode() { return code; }
            @Override public List<FileParseRegion> detect(FileParseRegionDetectionCommand command) { return regions; }
        };
    }

    private static FileParseRegionDetector chain(OcrParsingTestFixture fixture, FileParseRegionDetectorRegistry registry) throws Exception {
        return (FileParseRegionDetector) type("ChainFileParseRegionDetector").getConstructor(Supplier.class, ObjectMapper.class, FileParseArtifactPort.class)
                .newInstance((Supplier<FileParseRegionDetectorRegistry>) () -> registry, fixture.mapper, fixture.port);
    }

    private static FileParseRegionDetector http(OcrParsingTestFixture fixture, Server server, Long appId, int bytes, Duration timeout) throws Exception {
        var registration = type("HttpRegionService").getConstructor(Long.class, String.class, String.class, URI.class, String.class,
                Duration.class, Duration.class, int.class, int.class).newInstance(appId, "fixture", "1", server.uri(), "fixture-secret",
                Duration.ofSeconds(1), timeout, 1024 * 1024, bytes);
        assertThat(registration.toString()).doesNotContain("fixture-secret");
        return (FileParseRegionDetector) type("HttpFileParseRegionDetector").getConstructor(List.class, ObjectMapper.class, FileParseArtifactPort.class)
                .newInstance(List.of(registration), fixture.mapper, fixture.port);
    }

    private static Class<?> type(String name) throws Exception {
        Class<?> type = null;
        try { type = Class.forName("io.saasforge.fileparsing.adapter.region." + name); } catch (ClassNotFoundException ignored) { }
        assertThat(type).as("region implementation %s", name).isNotNull();
        return type;
    }

    private static FileParseRegionDetectionCommand command(OcrParsingTestFixture fixture, Map<String, Object> options) {
        var image = AutomaticFileParseRegionDetectorsTest.image();
        return new FileParseRegionDetectionCommand(fixture.context(FileParseStageCode.PREPROCESS, Map.of()),
                OcrParsingTestFixture.page(100L, 1L, 0, image.getWidth(), image.getHeight(), Map.of()), image, options);
    }

    private static Server server(int status, String response, AtomicInteger calls, ExchangeAssertion assertion) throws Exception {
        var http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/detect", exchange -> {
            calls.incrementAndGet();
            if (assertion != null) assertion.accept(exchange);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Location", "http://127.0.0.1:1/must-not-follow");
            byte[] body = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length);
            try (var output = exchange.getResponseBody()) { output.write(body); }
        });
        http.start(); return new Server(http);
    }
    @FunctionalInterface private interface ExchangeAssertion { void accept(com.sun.net.httpserver.HttpExchange exchange) throws java.io.IOException; }
    private record Server(HttpServer http) implements AutoCloseable {
        URI uri() { return URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/detect"); }
        @Override public void close() { http.stop(0); }
    }
}
