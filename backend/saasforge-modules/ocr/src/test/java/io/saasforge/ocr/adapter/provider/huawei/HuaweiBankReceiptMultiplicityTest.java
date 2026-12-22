package io.saasforge.ocr.adapter.provider.huawei;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ocr.application.OcrExecutionProfileRegistry;
import io.saasforge.ocr.application.OcrProfileSelection;
import io.saasforge.ocr.application.OcrProviderRegistry;
import io.saasforge.ocr.application.SynchronousOcrCommand;
import io.saasforge.ocr.application.SynchronousOcrRecognitionService;
import io.saasforge.ocr.domain.OcrField;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class HuaweiBankReceiptMultiplicityTest {
    private static final JsonMapper JSON = new JsonMapper();
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-10-24T01:02:03Z"), ZoneOffset.UTC);
    private static final URI SOURCE = URI.create("https://files.example.test/synthetic.png?token=synthetic");

    static Stream<Arguments> repeatedLabels() {
        return Stream.of(
                Arguments.of("账号", "receiptPairs[0][0].账号", "receiptPairs[0][2].账号"),
                Arguments.of("a/b~c.[0]", "receiptPairs[0][0].a/b~c.[0]", "receiptPairs[0][2].a/b~c.[0]"),
                Arguments.of("receiptPairs[0][2].account", "receiptPairs[0][0].receiptPairs[0][2].account",
                        "receiptPairs[0][2].receiptPairs[0][2].account"));
    }

    @ParameterizedTest
    @MethodSource("repeatedLabels")
    void retainsRepeatedNativeLabelsInOriginalPairOrderWithExactEvidence(String label, String firstKey, String secondKey) throws Exception {
        String response = receipt(new String[][]{{label, "TEST-A"}, {"currency", "SYN"}, {label, "TEST-B"}});
        try (var fixture = new Fixture(response)) {
            var actual = new AtomicReference<OcrProviderResult>();
            assertThatCode(() -> actual.set(provider(HttpClient.newHttpClient(), fixture.endpoint())
                    .recognize(request()))).doesNotThrowAnyException();
            var result = actual.get();
            assertThat(result.fields()).extracting(OcrField::key)
                    .containsExactly(firstKey, "receipts[0].currency", secondKey);
            assertThat(result.fields()).extracting(OcrField::value).containsExactly("TEST-A", "SYN", "TEST-B");
            var page = result.layout().pages().getFirst();
            assertThat(page.fields()).extracting(field -> field.key()).containsExactly(firstKey, "receipts[0].currency", secondKey);
            assertThat(page.fields()).extracting(field -> field.providerPath()).containsExactly(
                    "/result/bank_receipt_list/0/kv_pair_list/0/value",
                    "/result/bank_receipt_list/0/kv_pair_list/1/value",
                    "/result/bank_receipt_list/0/kv_pair_list/2/value");
            assertThat(page.groups().getFirst().fieldIds()).containsExactly("f1", "f2", "f3");
            assertThat(page.blocks()).allSatisfy(block -> assertThat(block.region()).isNull());
            assertThat(page.groups().getFirst().region()).isNotNull();
            assertThat(result.nativeEvidence().resolve("/result/bank_receipt_list/0/kv_pair_list/0/key").asString()).isEqualTo(label);
            assertThat(result.nativeEvidence().resolve("/result/bank_receipt_list/0/kv_pair_list/2/key").asString()).isEqualTo(label);
            assertThat(result.nativeEvidence().resolve("/result/bank_receipt_list/0/kv_pair_list/0/value").asString()).isEqualTo("TEST-A");
            assertThat(result.nativeEvidence().resolve("/result/bank_receipt_list/0/kv_pair_list/2/value").asString()).isEqualTo("TEST-B");
            assertThat(fixture.calls).hasValue(1);
        }
    }

    @Test
    void generatedPairKeysCannotCollideWithAUniqueNativeLabelThatLooksLikeTheNamespace() throws Exception {
        String response = receipt(new String[][]{{"account", "TEST-A"}, {"receiptPairs[0][2].account", "TEST-C"}, {"account", "TEST-B"}});
        try (var fixture = new Fixture(response)) {
            var actual = new AtomicReference<OcrProviderResult>();
            assertThatCode(() -> actual.set(provider(HttpClient.newHttpClient(), fixture.endpoint())
                    .recognize(request()))).doesNotThrowAnyException();
            assertThat(actual.get().fields()).extracting(OcrField::key).containsExactly(
                    "receiptPairs[0][0].account", "receipts[0].receiptPairs[0][2].account", "receiptPairs[0][2].account");
            assertThat(actual.get().fields()).extracting(OcrField::value).containsExactly("TEST-A", "TEST-C", "TEST-B");
        }
    }

    @Test
    void synchronousRecognitionAcceptsTheHttp200ReceiptWithoutRetryOrOverwritingPairs() throws Exception {
        try (var fixture = new Fixture(receipt(new String[][]{{"account", "TEST-A"}, {"account", "TEST-B"}}))) {
            var provider = provider(HttpClient.newHttpClient(), fixture.endpoint());
            var profiles = new OcrExecutionProfileRegistry(List.of(new OcrExecutionProfileRegistry.RegisteredProfile(
                    11L, "receipt", "v1", "huawei", Map.of("operation", "BANK_RECEIPT"), true)));
            var frozen = profiles.freeze(11L, new OcrProfileSelection("receipt", "v1"));
            var recognition = new SynchronousOcrRecognitionService(new OcrProviderRegistry(List.of(provider), null), profiles);
            var actual = new AtomicReference<OcrProviderResult>();
            assertThatCode(() -> actual.set(recognition.recognize(new SynchronousOcrCommand(
                    OcrRecognitionType.GENERAL_TEXT, SOURCE, "synthetic.png", "image/png", 200, 100, "huawei", frozen))))
                    .doesNotThrowAnyException();
            assertThat(actual.get().fields()).extracting(OcrField::key)
                    .containsExactly("receiptPairs[0][0].account", "receiptPairs[0][1].account");
            assertThat(actual.get().fields()).extracting(OcrField::value).containsExactly("TEST-A", "TEST-B");
            assertThat(actual.get().providerRequestId()).isEqualTo("synthetic-request");
            assertThat(actual.get().nativeEvidence().operation()).isEqualTo("bank-receipt");
            assertThat(fixture.path.get()).isEqualTo("/v2/synthetic-project/ocr/bank-receipt");
            assertThat(fixture.calls).hasValue(1);
        }
    }

    @Test
    void nativeBindingFreezesTheActualResponseMapperImplementation() {
        var client = mock(HttpClient.class);
        assertThat(provider(client, URI.create("https://ocr.example.test")).nativeBinding().orElseThrow()
                .implementationDependencies()).containsEntry("response-mapping", HuaweiOcrResponseMapper.class);
        verifyNoInteractions(client);
    }

    private static String receipt(String[][] pairs) {
        var result = JSON.createObjectNode();
        var receipts = result.putObject("result").put("bank_receipt_count", 1).putArray("bank_receipt_list");
        var receipt = receipts.addObject().put("kv_pair_count", pairs.length);
        receipt.set("bank_receipt_location", JSON.valueToTree(new int[][]{{0, 0}, {200, 0}, {200, 100}, {0, 100}}));
        var values = receipt.putArray("kv_pair_list");
        for (var pair : pairs) values.addObject().put("key", pair[0]).put("value", pair[1]);
        return JSON.writeValueAsString(result);
    }

    private static OcrProviderRequest request() {
        return new OcrProviderRequest(OcrRecognitionType.GENERAL_TEXT, SOURCE, "synthetic.png", "image/png", 200, 100);
    }

    private static HuaweiOcrProvider provider(HttpClient client, URI endpoint) {
        return new HuaweiOcrProvider(client, JSON, endpoint, "synthetic-project", "synthetic-ak", "synthetic-sk", null,
                HuaweiOcrProvider.TextOperation.BANK_RECEIPT, false, true, Duration.ofSeconds(2), CLOCK);
    }

    private static final class Fixture implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger calls = new AtomicInteger();
        private final AtomicReference<String> path = new AtomicReference<>();

        private Fixture(String response) throws Exception {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                path.set(exchange.getRequestURI().getPath());
                exchange.getRequestBody().readAllBytes();
                byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("X-Request-Id", "synthetic-request");
                exchange.sendResponseHeaders(200, bytes.length);
                try (var out = exchange.getResponseBody()) { out.write(bytes); }
            });
            server.start();
        }

        private URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort()); }
        @Override public void close() { server.stop(0); }
    }
}
