package io.saasforge.ocr.adapter.provider;

import com.sun.net.httpserver.HttpServer;
import io.saasforge.ocr.adapter.provider.customhttp.CustomHttpOcrProvider;
import io.saasforge.ocr.domain.OcrLayout;
import io.saasforge.ocr.domain.OcrLayout.BlockKind;
import io.saasforge.ocr.domain.OcrLayout.Frame;
import io.saasforge.ocr.domain.OcrLayout.Point;
import io.saasforge.ocr.domain.OcrProviderResult;
import io.saasforge.ocr.domain.OcrRecognitionType;
import io.saasforge.ocr.port.OcrProvider.OcrProviderRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OcrLayoutContractTest {
    private final JsonMapper json = new JsonMapper();

    @Test
    void pixelsAreNotClippedOrRotatedAndMissingDimensionsAreNotInvented() {
        List<Point> pixels = List.of(new Point(-10, 20), new Point(110, 20), new Point(110, 60), new Point(-10, 60));
        var region = OcrGeometry.polygon(pixels, Frame.INPUT_IMAGE, 100, 200);
        assertThat(region.pixelPolygon()).isEqualTo(pixels);
        assertThat(region.normalizedPolygon()).containsExactly(new Point(-0.1, 0.1), new Point(1.1, 0.1),
                new Point(1.1, 0.3), new Point(-0.1, 0.3));
        assertThat(OcrGeometry.polygon(pixels, Frame.INPUT_IMAGE, null, null).normalizedPolygon()).isEmpty();
        assertThat(OcrGeometry.polygon(pixels, Frame.DESKEWED_IMAGE, 100, 200).normalizedPolygon()).isEmpty();
        assertThat(OcrGeometry.polygon(List.of(new Point(0, 0)), Frame.INPUT_IMAGE, 100, 200)).isNull();
        assertThat(OcrGeometry.points(java.util.Arrays.asList(new Point(0, 0), null, new Point(1, 1)), Point::x, Point::y)).isEmpty();
    }

    @Test
    void repeatedValuesKeepDifferentEvidenceAndAliasesNeverOverwriteNativeFields() {
        var builder = new OcrLayoutBuilder("test", 100, 200, 90);
        builder.field("birthDate", "same", 98, null, "/one");
        builder.field("dateOfBirth", "different", 99, null, "/two");
        builder.field("name", "same", null, null, "/three");
        var page = builder.build(OcrRecognitionType.ID_CARD).pages().getFirst();
        assertThat(page.fields()).hasSize(3);
        assertThat(page.fields().getFirst().sourceBlockIds()).doesNotContainAnyElementsOf(page.fields().get(2).sourceBlockIds());
        assertThat(page.fields().get(1).value()).isEqualTo("different");
        assertThat(page.fields()).allSatisfy(field -> assertThat(field.derivedFrom()).isNull());
        assertThat(page.rotationDegrees()).isEqualTo(90);
    }

    @Test
    void rejectsDanglingAndForgedFieldEvidence() {
        OcrLayout original = sample();
        var tree = json.valueToTree(original);
        var field = (tools.jackson.databind.node.ObjectNode) tree.path("pages").path(0).path("fields").path(0);
        field.putArray("sourceBlockIds").add("nonexistent");
        assertThatThrownBy(() -> json.treeToValue(tree, OcrLayout.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var normalized = json.valueToTree(original);
        ((tools.jackson.databind.node.ObjectNode) normalized.path("pages").path(0).path("blocks").path(0)
                .path("region").path("normalizedPolygon").path(0)).put("x", 0.99);
        assertThatThrownBy(() -> json.treeToValue(normalized, OcrLayout.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void newAndOldResultJsonRoundTripWithoutChangingLegacyCollections() {
        var old = new OcrProviderResult("r", "ID_CARD", null, null, null, null);
        assertThat(json.treeToValue(json.valueToTree(old), OcrProviderResult.class)).isEqualTo(old);
        var enriched = new OcrProviderResult("r", "ID_CARD", old.fields(), old.textBlocks(), old.tables(), old.warnings(), sample());
        assertThat(json.treeToValue(json.valueToTree(enriched), OcrProviderResult.class)).isEqualTo(enriched);
    }

    @Test
    void aliasesCannotClaimAnotherNativePathOrConfidence() {
        var builder = new OcrLayoutBuilder("test", 100, 200, null);
        builder.field("birthDate", "2000-01-01", 95, null, "/birth");
        var layout = builder.build(OcrRecognitionType.ID_CARD);
        var path = json.valueToTree(layout);
        ((tools.jackson.databind.node.ObjectNode) path.path("pages").path(0).path("fields").path(1))
                .put("providerPath", "/unrelated");
        assertThatThrownBy(() -> json.treeToValue(path, OcrLayout.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
        var confidence = json.valueToTree(layout);
        ((tools.jackson.databind.node.ObjectNode) confidence.path("pages").path(0).path("fields").path(1))
                .put("confidence", 1.0);
        assertThatThrownBy(() -> json.treeToValue(confidence, OcrLayout.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void customHttpPreservesOptionalLayoutAndRejectsInvalidEvidence() throws Exception {
        var body = new java.util.concurrent.atomic.AtomicReference<>(json.writeValueAsString(
                new OcrProviderResult("r", "ID_CARD", null, null, null, null, sample())));
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getRequestBody().readAllBytes();
            byte[] bytes = body.get().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (var stream = exchange.getResponseBody()) { stream.write(bytes); }
        });
        server.start();
        try {
            var provider = new CustomHttpOcrProvider(HttpClient.newHttpClient(), json,
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort()), Duration.ofSeconds(5));
            var request = new OcrProviderRequest(OcrRecognitionType.ID_CARD, URI.create("https://files.example.test/a.png"), "a.png", "image/png");
            assertThat(provider.recognize(request).layout()).isEqualTo(sample());
            var pixelsOnly = json.valueToTree(sample());
            var page = (tools.jackson.databind.node.ObjectNode) pixelsOnly.path("pages").path(0);
            page.putNull("width"); page.putNull("height");
            ((tools.jackson.databind.node.ObjectNode) page.path("blocks").path(0).path("region")).putArray("normalizedPolygon");
            var response = json.valueToTree(new OcrProviderResult("r", "ID_CARD", null, null, null, null));
            ((tools.jackson.databind.node.ObjectNode) response).set("layout", pixelsOnly);
            body.set(json.writeValueAsString(response));
            var sized = new OcrProviderRequest(request.recognitionType(), request.fileUrl(), request.filename(), request.contentType(), 100, 200);
            assertThat(provider.recognize(sized).layout()).isEqualTo(sample());
            body.set(body.get().replace("\"b1\"]", "\"missing\"]"));
            assertThatThrownBy(() -> provider.recognize(request)).isInstanceOfSatisfying(ProviderException.class,
                    error -> { assertThat(error.retryable()).isFalse(); assertThat(error.errorCode()).isEqualTo("CUSTOM_HTTP_INVALID_RESPONSE"); });
        } finally { server.stop(0); }
    }

    @Test
    void documentGroupsSurviveNormalizationAndCannotReferenceMissingFields() {
        var builder = new OcrLayoutBuilder("native", null, null, null);
        String field = builder.fieldWithId("receipts[0].currency", "SYN", null, null, "/result/receipts/0/kv/0/value");
        builder.group("document", builder.region(List.of(new Point(0, 0), new Point(100, 0), new Point(100, 50), new Point(0, 50))),
                List.of(field), "/result/receipts/0");
        var original = builder.build(OcrRecognitionType.GENERAL_TEXT);
        var normalized = OcrLayoutNormalizer.normalize(original, 100, 100);
        assertThat(normalized.pages().getFirst().groups()).hasSize(1);
        assertThat(normalized.pages().getFirst().groups().getFirst().region().normalizedPolygon().get(2)).isEqualTo(new Point(1, 0.5));
        assertThat(normalized.pages().getFirst().groups().getFirst().fieldIds()).containsExactly(field);
        var tree = json.valueToTree(normalized);
        ((tools.jackson.databind.node.ObjectNode) tree.path("pages").path(0).path("groups").path(0)).putArray("fieldIds").add("missing");
        assertThatThrownBy(() -> json.treeToValue(tree, OcrLayout.class)).hasRootCauseInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void oldPageJsonOmitsEmptyGroupsAndStillReadsWithoutGroups() {
        var tree = json.valueToTree(sample());
        assertThat(tree.path("pages").path(0).has("groups")).isFalse();
        assertThat(json.treeToValue(tree, OcrLayout.class).pages().getFirst().groups()).isEmpty();
    }

    private OcrLayout sample() {
        var builder = new OcrLayoutBuilder("test", 100, 200, null);
        builder.field("name", "Example", 95, builder.region(List.of(new Point(10, 20), new Point(50, 20),
                new Point(50, 40), new Point(10, 40))), "/fields/name");
        builder.block(BlockKind.TEXT, "Example", null, null, "/text/0");
        return builder.build(OcrRecognitionType.ID_CARD);
    }
}
