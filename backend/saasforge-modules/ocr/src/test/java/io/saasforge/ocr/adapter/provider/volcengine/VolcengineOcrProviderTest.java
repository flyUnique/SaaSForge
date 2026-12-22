package io.saasforge.ocr.adapter.provider.volcengine;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class VolcengineOcrProviderTest {
    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-23T01:02:03Z"), ZoneOffset.UTC);
    static final String TEXT = """
            {"code":10000,"request_id":"test-request","data":{
              "line_texts":["synthetic first","synthetic second","synthetic third"],
              "line_probs":[0.97,null,5],
              "polygons":[[[10,20],[30,20],[30,40],[10,40]],[[1,null]]],
              "line_rects":[{"x":99,"y":99,"width":2,"height":2},{"x":50,"y":60,"width":10,"height":20}]
            }}
            """;

    @Test
    void sendsSignedFormWithExactUrlAndPreservesTextGeometryAndOrder() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var body = new AtomicReference<String>();
        var query = new AtomicReference<String>();
        var headers = new AtomicReference<com.sun.net.httpserver.Headers>();
        server.createContext("/", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            query.set(exchange.getRequestURI().getRawQuery()); headers.set(exchange.getRequestHeaders());
            byte[] bytes = TEXT.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var result = provider(HttpClient.newHttpClient(), endpoint(server), "test-session-token").recognize(request(OcrRecognitionType.GENERAL_TEXT, true));
            assertThat(query.get()).isEqualTo("Action=OCRNormal&Version=2020-08-26");
            assertThat(body.get()).isEqualTo("image_url=https%3A%2F%2Ffiles.example.test%2Finput.png%3Ftoken%3Da%2Bb%26name%3D%25E4%25B8%25AD");
            assertThat(headers.get().getFirst("Content-Type")).isEqualTo("application/x-www-form-urlencoded");
            assertThat(headers.get().getFirst("X-Date")).isEqualTo("20261023T010203Z");
            assertThat(headers.get().getFirst("X-Security-Token")).isEqualTo("test-session-token");
            assertThat(headers.get().getFirst("X-Content-Sha256")).isEqualTo("a33d646e8e5bc3ca3dd5d9941866754134f3dfd6eab9aa2928ec1ec12a2886dc");
            assertThat(headers.get().getFirst("Authorization")).contains("/cn-north-1/cv/request", "x-security-token");
            assertThat(result.nativeEvidence()).isNotNull();
            assertThat(result.nativeEvidence().adapterCode()).isEqualTo("volcengine");
            assertThat(result.nativeEvidence().resolve("/data/line_texts/0").asText()).isEqualTo("synthetic first");
            assertThat(result.providerRequestId()).isEqualTo("test-request");
            assertThat(result.documentType()).isEqualTo("GENERAL_TEXT");
            assertThat(result.textBlocks()).extracting(b -> b.text()).containsExactly("synthetic first", "synthetic second", "synthetic third");
            var page = result.layout().pages().getFirst();
            assertThat(result.layout().providerCode()).isEqualTo("volcengine");
            assertThat(page.blocks().getFirst().confidence()).isEqualTo(0.97);
            assertThat(page.blocks().get(1).confidence()).isNull();
            assertThat(page.blocks().get(2).confidence()).isNull();
            assertThat(page.blocks().getFirst().providerPath()).isEqualTo("/data/line_texts/0");
            assertThat(page.blocks().getFirst().region().pixelPolygon().getFirst()).isEqualTo(new Point(10, 20));
            assertThat(page.blocks().getFirst().region().normalizedPolygon().getFirst()).isEqualTo(new Point(0.1, 0.1));
            assertThat(page.blocks().get(1).region().pixelPolygon().getFirst()).isEqualTo(new Point(50, 60));
            assertThat(page.blocks().get(2).region()).isNull();
            assertThat(page.fields()).isEmpty();
            assertThat(result.tables()).isEmpty();
        } finally { server.stop(0); }
    }

    @Test
    void mapsIdCardV3BothSidesAndAliasesWithoutInventingFieldCoordinatesOrRetainingCrops() {
        var result = VolcengineOcrResponseMapper.map(new JsonMapper().readTree("""
                {"code":10000,"request_id":"id-test","data":{
                  "card_front":{"name":"synthetic-person","gender":"synthetic-sex","ethnicity":"synthetic-group",
                    "date_of_birth":"2000.01.01","domicile":"synthetic-address","id_number":"synthetic-id",
                    "card_corners":[0,0,100,0,100,100,0,100],"face_img":"must-not-persist","card_img":"must-not-persist"},
                  "card_back":{"issue_authority":"synthetic-authority","valid_period":"synthetic-period"},
                  "quality_codes":[0,10,999]}}
                """), request(OcrRecognitionType.ID_CARD, true));
        assertThat(result.fields()).extracting(f -> f.key()).contains("name", "sex", "ethnicity", "birthDate", "dateOfBirth", "address", "idNumber", "issuingAuthority", "validDate");
        assertThat(result.warnings()).containsExactly("volcengine:quality:10", "volcengine:quality:999");
        var page = result.layout().pages().getFirst();
        var birth = page.fields().stream().filter(f -> f.key().equals("birthDate")).findFirst().orElseThrow();
        var alias = page.fields().stream().filter(f -> f.key().equals("dateOfBirth")).findFirst().orElseThrow();
        assertThat(birth.providerPath()).isEqualTo("/data/card_front/date_of_birth");
        assertThat(alias.derivedFrom()).isEqualTo(birth.id());
        assertThat(alias.sourceBlockIds()).isEqualTo(birth.sourceBlockIds());
        assertThat(page.blocks()).allSatisfy(b -> { assertThat(b.region()).isNull(); assertThat(b.confidence()).isNull(); });
        assertThat(new JsonMapper().writeValueAsString(result)).doesNotContain("must-not-persist", "card_corners");
    }

    @Test
    void permitsBackOnlyAndEmptyRecognitionAndKeepsUnknownDimensionsUnknown() {
        var mapper = new JsonMapper();
        var back = VolcengineOcrResponseMapper.map(mapper.readTree("""
                {"code":10000,"data":{"card_front":null,"card_back":{"issue_authority":"synthetic"}}}
                """), request(OcrRecognitionType.ID_CARD, false));
        assertThat(back.fields()).extracting(f -> f.key()).containsExactly("issueAuthority", "issuingAuthority");
        var text = VolcengineOcrResponseMapper.map(mapper.readTree(TEXT), request(OcrRecognitionType.ADDRESS_PROOF, false));
        assertThat(text.documentType()).isEqualTo("ADDRESS_PROOF");
        assertThat(text.layout().pages().getFirst().width()).isNull();
        assertThat(text.layout().pages().getFirst().blocks().getFirst().region().normalizedPolygon()).isEmpty();
        assertThat(VolcengineOcrResponseMapper.map(mapper.readTree("{\"code\":10000,\"data\":{\"line_texts\":[]}}"), request(OcrRecognitionType.GENERAL_TEXT, false)).textBlocks()).isEmpty();
    }

    @Test
    void preservesNoCardQualityWarningWhenNeitherSideWasDetected() {
        var result = VolcengineOcrResponseMapper.map(new JsonMapper().readTree("""
                {"code":10000,"data":{"card_front":null,"card_back":null,"quality_codes":[20]}}
                """), request(OcrRecognitionType.ID_CARD, false));
        assertThat(result.fields()).isEmpty();
        assertThat(result.warnings()).containsExactly("volcengine:quality:20");
        assertThat(result.layout().pages().getFirst().blocks()).isEmpty();
    }

    @Test
    void preservesIndexesWhenBlankOrDuplicateTextHasDifferentSourceGeometry() {
        var result = VolcengineOcrResponseMapper.map(new JsonMapper().readTree("""
                {"code":10000,"data":{"line_texts":["","same","same"],"line_probs":[0.1,0.2,0.3],
                "polygons":[[],[[10,10],[20,10],[20,20],[10,20]],[[50,10],[60,10],[60,20],[50,20]]]}}
                """), request(OcrRecognitionType.GENERAL_TEXT, true));
        var blocks = result.layout().pages().getFirst().blocks();
        assertThat(blocks).extracting(b -> b.providerPath()).containsExactly("/data/line_texts/1", "/data/line_texts/2");
        assertThat(blocks.getFirst().region().pixelPolygon().getFirst()).isEqualTo(new Point(10, 10));
        assertThat(blocks.getLast().region().pixelPolygon().getFirst()).isEqualTo(new Point(50, 10));
        assertThat(blocks).extracting(b -> b.confidence()).containsExactly(0.2, 0.3);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"code\":10000}", "{\"code\":10000,\"data\":{}}", "{\"code\":10000,\"data\":{\"line_texts\":[123]}}",
            "{\"code\":4294977296,\"data\":{\"line_texts\":[]}}"})
    void rejectsMalformedSuccessRatherThanReturningAnEmptySuccessfulResult(String value) {
        assertThatThrownBy(() -> VolcengineOcrResponseMapper.map(new JsonMapper().readTree(value), request(OcrRecognitionType.GENERAL_TEXT, true)))
                .isInstanceOf(ProviderException.class);
    }

    @Test
    void routesIdCardExplicitlyToV3AndRejectsUnsupportedTypesBeforeNetwork() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var calls = new AtomicInteger();
        server.createContext("/", exchange -> {
            calls.incrementAndGet();
            assertThat(exchange.getRequestURI().getRawQuery()).isEqualTo("Action=IDCard&Version=2020-08-26");
            assertThat(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)).endsWith("&version=v3");
            byte[] bytes = "{\"code\":10000,\"data\":{\"card_front\":{},\"card_back\":null}}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var out = exchange.getResponseBody()) { out.write(bytes); }
        });
        server.start();
        try {
            var provider = provider(HttpClient.newHttpClient(), endpoint(server), null);
            provider.recognize(request(OcrRecognitionType.ID_CARD, false));
            for (var type : new OcrRecognitionType[]{OcrRecognitionType.TABLE, OcrRecognitionType.PASSPORT}) {
                assertThatThrownBy(() -> provider.recognize(request(type, false))).isInstanceOfSatisfying(ProviderException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo("VOLCENGINE_UNSUPPORTED_TYPE"); assertThat(error.retryable()).isFalse();
                });
            }
            assertThat(calls).hasValue(1);
        } finally { server.stop(0); }
    }

    @Test
    void classifiesHttpAndBusinessFailuresWithoutLeakingResponseTextAndBoundsAllBodies() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var status = new AtomicInteger(200); var body = new AtomicReference<>("{\"code\":50207,\"message\":\"sensitive-upstream-text\"}");
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes(); byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status.get(), 0);
            try (var out = exchange.getResponseBody()) { out.write(bytes); } catch (IOException cancelled) { }
        });
        server.start();
        try {
            var provider = provider(HttpClient.newHttpClient(), endpoint(server), null);
            failure(provider, "VOLCENGINE_BUSINESS_ERROR", false);
            for (int code : new int[]{50429, 50430, 50500, 50501}) {
                body.set("{\"code\":" + code + "}"); failure(provider, "VOLCENGINE_BUSINESS_ERROR", true);
            }
            body.set("{\"ResponseMetadata\":{\"Error\":{\"Code\":\"SignatureDoesNotMatch\",\"Message\":\"sensitive-upstream-text\"}}}");
            failure(provider, "VOLCENGINE_OPENAPI_ERROR", false);
            body.set("{\"ResponseMetadata\":{\"Error\":{\"Code\":\"Throttling\"}}}");
            failure(provider, "VOLCENGINE_THROTTLED", true);
            for (int code : new int[]{401, 413, 429, 500, 503, 302}) {
                status.set(code); failure(provider, "VOLCENGINE_HTTP_" + code, code == 429 || code >= 500);
            }
            status.set(200); body.set("not-json"); failure(provider, "VOLCENGINE_INVALID_RESPONSE", false);
            status.set(502); body.set("{\"code\":50205,\"message\":\"sensitive-upstream-text\"}");
            failure(provider, "VOLCENGINE_BUSINESS_ERROR", false);
            body.set("x".repeat(16 * 1024 * 1024 + 1));
            for (int code : new int[]{200, 500}) { status.set(code); failure(provider, "VOLCENGINE_RESPONSE_TOO_LARGE", false); }
        } finally { server.stop(0); }
    }

    @Test
    void retriesTransportFailuresAndRestoresInterruption() throws Exception {
        var client = mock(HttpClient.class); var provider = provider(client, URI.create("https://visual.volcengineapi.com"), null);
        doThrow(new IOException("sensitive-upstream-text")).when(client).send(any(), any()); failure(provider, "VOLCENGINE_NETWORK_ERROR", true);
        doThrow(new HttpTimeoutException("timeout")).when(client).send(any(), any()); failure(provider, "VOLCENGINE_TIMEOUT", true);
        doThrow(new InterruptedException("cancelled")).when(client).send(any(), any());
        try { failure(provider, "VOLCENGINE_INTERRUPTED", true); assertThat(Thread.currentThread().isInterrupted()).isTrue(); }
        finally { Thread.interrupted(); }
        var unused = mock(HttpClient.class);
        assertThatThrownBy(() -> provider(unused, URI.create("https://visual.volcengineapi.com"), null).recognize(request(OcrRecognitionType.TABLE, false))).isInstanceOf(ProviderException.class);
        verifyNoInteractions(unused);
    }

    private static VolcengineOcrProvider provider(HttpClient client, URI endpoint, String token) {
        return new VolcengineOcrProvider(client, new JsonMapper(), endpoint, "cn-north-1", "test-access-key", "test-secret-key", token, Duration.ofSeconds(5), CLOCK);
    }
    private static URI endpoint(HttpServer server) { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }
    private static OcrProviderRequest request(OcrRecognitionType type, boolean dimensions) {
        return new OcrProviderRequest(type, URI.create("https://files.example.test/input.png?token=a+b&name=%E4%B8%AD"), "input.png", "image/png", dimensions ? 100 : null, dimensions ? 200 : null);
    }
    private static void failure(VolcengineOcrProvider provider, String code, boolean retryable) {
        assertThatThrownBy(() -> provider.recognize(request(OcrRecognitionType.GENERAL_TEXT, false)))
                .isInstanceOfSatisfying(ProviderException.class, error -> {
                    assertThat(error.errorCode()).isEqualTo(code); assertThat(error.retryable()).isEqualTo(retryable);
                    if(code.startsWith("VOLCENGINE_HTTP_") || java.util.Set.of("VOLCENGINE_BUSINESS_ERROR","VOLCENGINE_OPENAPI_ERROR","VOLCENGINE_THROTTLED","VOLCENGINE_SERVICE_ERROR").contains(code)) assertThat(error.outcomeKnown()).isTrue();
                    assertThat(error.getMessage()).doesNotContain("sensitive-upstream-text", "test-secret-key"); assertThat(error.getCause()).isNull();
                });
    }
}
