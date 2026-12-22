package io.saasforge.ocr.adapter.provider.huawei;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ocr.adapter.provider.ProviderException;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class HuaweiOcrProviderTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-24T01:02:03Z"), ZoneOffset.UTC);
    private static final String TEXT = """
            {"result":{"direction":90,"words_block_count":2,"words_block_list":[
            {"words":"synthetic","confidence":0.98,"location":[[10,20],[30,20],[30,40],[10,40]]},
            {"words":"synthetic"}]}}
            """;

    @Test
    void registeredProfileSelectsOperationAndFlagsWithoutMutatingProviderDefault() throws Exception {
        try (var fixture = new Fixture(TEXT, 200)) {
            var registry = new io.saasforge.ocr.application.OcrExecutionProfileRegistry(java.util.List.of(
                    new io.saasforge.ocr.application.OcrExecutionProfileRegistry.RegisteredProfile(11L, "text", "v1", "huawei",
                            java.util.Map.of("operation", "GENERAL_TEXT"), true)));
            var frozen = registry.freeze(11L, new io.saasforge.ocr.application.OcrProfileSelection("text", "v1"));
            var legacy = request(OcrRecognitionType.GENERAL_TEXT);
            var result = provider(fixture, HuaweiOcrProvider.TextOperation.BANK_RECEIPT).recognize(new OcrProviderRequest(
                    legacy.recognitionType(), legacy.fileUrl(), legacy.filename(), legacy.contentType(), 200, 100, frozen));
            assertThat(fixture.path.get()).endsWith("/general-text");
            assertThat(result.nativeEvidence().operation()).isEqualTo("general-text");
            assertThat(result.nativeEvidence().resolve("/result/words_block_list/0/words").asText()).isEqualTo("synthetic");
        }
    }

    @Test
    void signsExactUrlRequestAndPreservesNativeTextEvidence() throws Exception {
        try (var fixture = new Fixture(TEXT, 200)) {
            var result = provider(fixture, HuaweiOcrProvider.TextOperation.GENERAL_TEXT).recognize(request(OcrRecognitionType.GENERAL_TEXT));
            assertThat(result.nativeEvidence()).isNotNull();
            assertThat(result.nativeEvidence().adapterCode()).isEqualTo("huawei");
            assertThat(fixture.path.get()).isEqualTo("/v2/synthetic-project/ocr/general-text");
            var payload = JSON.readTree(fixture.body.get());
            assertThat(payload.path("url").asText()).isEqualTo(request(OcrRecognitionType.GENERAL_TEXT).fileUrl().toString());
            assertThat(payload.path("detect_direction").asBoolean()).isTrue();
            assertThat(payload.has("image")).isFalse();
            assertThat(fixture.headers.get().getFirst("Authorization")).startsWith("SDK-HMAC-SHA256 Access=synthetic-ak, SignedHeaders=");
            assertThat(fixture.headers.get().getFirst("X-Sdk-Date")).isEqualTo("20261024T010203Z");
            assertThat(fixture.headers.get().getFirst("X-Security-Token")).isEqualTo("synthetic-token");
            assertThat(result.providerRequestId()).isEqualTo("synthetic-request");
            assertThat(result.textBlocks()).hasSize(2);
            var page = result.layout().pages().getFirst();
            assertThat(page.blocks()).hasSize(2);
            assertThat(page.blocks().getFirst().confidence()).isEqualTo(0.98);
            assertThat(page.blocks().getFirst().region().normalizedPolygon().getFirst()).isEqualTo(new Point(0.05, 0.2));
            assertThat(page.blocks().getFirst().providerPath()).isEqualTo("/result/words_block_list/0/words");
            assertThat(page.blocks().get(1).region()).isNull();
        }
    }

    @Test
    void retainsSeveralReceiptsAndScalarKvWithoutInventingFieldCoordinates() throws Exception {
        String response = """
                {"result":{"bank_receipt_count":2,"bank_receipt_list":[
                {"kv_pair_count":2,"bank_receipt_location":[[0,0],[200,0],[200,50],[0,50]],
                 "kv_pair_list":[{"key":"currency","value":"SYN"},{"key":"date","value":20261024}]},
                {"kv_pair_count":1,"kv_pair_list":[{"key":"currency","value":"OTHER"}]}]}}
                """;
        try (var fixture = new Fixture(response, 200)) {
            var result = provider(fixture, HuaweiOcrProvider.TextOperation.BANK_RECEIPT).recognize(request(OcrRecognitionType.GENERAL_TEXT));
            assertThat(fixture.path.get()).endsWith("/bank-receipt");
            assertThat(JSON.readTree(fixture.body.get()).path("erase_seal").asBoolean()).isTrue();
            assertThat(result.fields()).extracting(field -> field.key()).containsExactly("receipts[0].currency", "receipts[0].date", "receipts[1].currency");
            assertThat(result.fields().get(1).value()).isEqualTo("20261024");
            var page = result.layout().pages().getFirst();
            assertThat(page.groups()).hasSize(2);
            assertThat(page.groups().getFirst().fieldIds()).containsExactly("f1", "f2");
            assertThat(page.groups().getFirst().region().normalizedPolygon().get(2)).isEqualTo(new Point(1, 0.5));
            assertThat(page.blocks()).allSatisfy(block -> assertThat(block.region()).isNull());
            assertThat(page.fields().get(1).providerPath()).isEqualTo("/result/bank_receipt_list/0/kv_pair_list/1/value");
            assertThat(JSON.readValue(JSON.writeValueAsBytes(result), result.getClass())).isEqualTo(result);
        }
    }

    @Test
    void mapsTableSpansTextAndNativeCellEvidence() throws Exception {
        String response = """
                {"result":{"words_region_count":2,"words_region_list":[
                {"type":"text","words_block_list":[{"words":"title","confidence":0.9}]},
                {"type":"table","words_block_list":[
                  {"words":"merged","rows":[0,1],"columns":[0],"confidence":0.95,
                   "cell_location":[[0,0],[100,0],[100,100],[0,100]],
                   "words_list":[{"words":"merged","location":[[10,10],[30,10],[30,20],[10,20]]}]},
                  {"words":"second","rows":[0],"columns":[1],"location":[[110,10],[140,10],[140,20],[110,20]]}]}]}}
                """;
        try (var fixture = new Fixture(response, 200)) {
            var result = provider(fixture, HuaweiOcrProvider.TextOperation.BANK_RECEIPT).recognize(request(OcrRecognitionType.TABLE));
            assertThat(fixture.path.get()).endsWith("/general-table");
            assertThat(JSON.readTree(fixture.body.get()).path("return_text_location").asBoolean()).isTrue();
            assertThat(result.tables().getFirst().rows()).containsExactly(java.util.List.of("merged", "second"), java.util.List.of("", ""));
            var table = result.layout().pages().getFirst().tables().getFirst();
            assertThat(table.rowCount()).isEqualTo(2);
            assertThat(table.columnCount()).isEqualTo(2);
            assertThat(table.cells().getFirst().rowSpan()).isEqualTo(2);
            assertThat(table.cells().getFirst().sourceBlockIds()).hasSize(2);
            assertThat(result.layout().pages().getFirst().blocks()).filteredOn(block ->
                    block.kind() == BlockKind.TEXT
                            && block.providerPath().equals("/result/words_region_list/1/words_block_list/1/words"))
                    .singleElement().satisfies(block -> assertThat(block.region().pixelPolygon().getFirst()).isEqualTo(new Point(110, 10)));
            assertThat(result.textBlocks()).extracting(block -> block.text()).contains("title", "merged", "second");
        }
    }

    @Test
    void preservesNumericKvPrecisionWithoutBinaryFloatingPointRounding() throws Exception {
        String response = """
                {"result":{"bank_receipt_list":[{"kv_pair_list":[{"key":"amount","value":1234567890123456.7890123}]}]}}
                """;
        try (var fixture = new Fixture(response, 200)) {
            var result = provider(fixture, HuaweiOcrProvider.TextOperation.BANK_RECEIPT).recognize(request(OcrRecognitionType.GENERAL_TEXT));
            assertThat(result.fields().getFirst().value()).isEqualTo("1234567890123456.7890123");
        }
    }

    @Test
    void appliesOneDenseTableBudgetAcrossAllRegions() throws Exception {
        String table = "{\"type\":\"table\",\"words_block_list\":[{\"words\":\"sparse\",\"rows\":[999],\"columns\":[999]}]}";
        String response = "{\"result\":{\"words_region_list\":[" + table + "," + table + "]}}";
        try (var fixture = new Fixture(response, 200)) {
            assertThatThrownBy(() -> provider(fixture, HuaweiOcrProvider.TextOperation.GENERAL_TEXT).recognize(request(OcrRecognitionType.TABLE)))
                    .isInstanceOfSatisfying(ProviderException.class, failure -> assertThat(failure.retryable()).isFalse());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"result\":{\"words_block_list\":[]},\"result\":{\"words_block_list\":[]}}",
            "{\"result\":{\"words_block_list\":[]}} {}", "{}", "null", "{\"result\":{}}", "{\"result\":{\"words_block_list\":[{\"words\":{}}]}}",
            "{\"result\":{\"words_block_list\":[],\"words_block_count\":1}}", "{\"error_code\":\"bad\",\"error_msg\":\"secret-url\"}"})
    void rejectsMalformedOrBusinessFailureWithoutExposingRawMessages(String response) throws Exception {
        try (var fixture = new Fixture(response, 200)) {
            assertThatThrownBy(() -> provider(fixture, HuaweiOcrProvider.TextOperation.GENERAL_TEXT).recognize(request(OcrRecognitionType.GENERAL_TEXT)))
                    .isInstanceOf(ProviderException.class).hasMessageNotContaining("secret-url")
                    .satisfies(failure -> assertThat(((ProviderException) failure).retryable()).isFalse());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 429, 500, 503})
    void classifiesHttpErrors(int status) throws Exception {
        try (var fixture = new Fixture("{\"error_msg\":\"secret\"}", status)) {
            assertThatThrownBy(() -> provider(fixture, HuaweiOcrProvider.TextOperation.GENERAL_TEXT).recognize(request(OcrRecognitionType.GENERAL_TEXT)))
                    .isInstanceOf(ProviderException.class).hasMessageNotContaining("secret")
                    .satisfies(failure -> assertThat(((ProviderException) failure).retryable()).isEqualTo(status == 429 || status >= 500));
        }
    }

    @Test
    void validEmptyTextAndUnsupportedTypeHaveDifferentOutcomes() throws Exception {
        try (var fixture = new Fixture("{\"result\":{\"words_block_list\":[],\"words_block_count\":0}}", 200)) {
            assertThat(provider(fixture, HuaweiOcrProvider.TextOperation.GENERAL_TEXT).recognize(request(OcrRecognitionType.GENERAL_TEXT)).textBlocks()).isEmpty();
        }
        var client = mock(HttpClient.class);
        var provider = new HuaweiOcrProvider(client, JSON, URI.create("https://ocr.example.test"), "project", "ak", "sk", null,
                HuaweiOcrProvider.TextOperation.GENERAL_TEXT, false, true, Duration.ofSeconds(2), CLOCK);
        assertThatThrownBy(() -> provider.recognize(request(OcrRecognitionType.PASSPORT))).isInstanceOf(ProviderException.class);
        verifyNoInteractions(client);
    }

    private static HuaweiOcrProvider provider(Fixture fixture, HuaweiOcrProvider.TextOperation operation) {
        return new HuaweiOcrProvider(HttpClient.newHttpClient(), JSON, fixture.endpoint(), "synthetic-project", "synthetic-ak", "synthetic-sk",
                "synthetic-token", operation, false, true, Duration.ofSeconds(2), CLOCK);
    }
    private static OcrProviderRequest request(OcrRecognitionType type) {
        return new OcrProviderRequest(type, URI.create("https://files.example.test/image.png?token=a%2Bb&other=x"), "synthetic.png", "image/png", 200, 100);
    }
    private static final class Fixture implements AutoCloseable {
        final HttpServer server;
        final AtomicReference<String> body = new AtomicReference<>();
        final AtomicReference<String> path = new AtomicReference<>();
        final AtomicReference<com.sun.net.httpserver.Headers> headers = new AtomicReference<>();
        Fixture(String response, int status) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                body.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
                path.set(exchange.getRequestURI().getPath()); headers.set(exchange.getRequestHeaders());
                byte[] bytes = response.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("X-Request-Id", "synthetic-request");
                exchange.sendResponseHeaders(status, bytes.length);
                try (var out = exchange.getResponseBody()) { out.write(bytes); }
            });
            server.start();
        }
        URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }
        public void close() { server.stop(0); }
    }
}
