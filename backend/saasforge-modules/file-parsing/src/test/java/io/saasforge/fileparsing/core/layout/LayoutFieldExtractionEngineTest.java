package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LayoutFieldExtractionEngineTest {
    private final ObjectMapper mapper = new JsonMapper();
    private final LayoutFieldExtractionEngine engine = new LayoutFieldExtractionEngine();

    @Test
    void extractsAllFiveDirectionsWithNormalizedDistanceAndKeepsNativeEvidence() {
        var layout = layout(block("anchor", "Label", .4, .4), block("right", "R", .6, .4),
                block("below", "B", .4, .6), block("left", "L", .2, .4), block("above", "A", .4, .2));
        var result = engine.extract(layout, json("""
                {"version":"v2","fields":[
                {"target":"/right","anchor":{"text":"Label"},"direction":"RIGHT","maxDistance":0.2},
                {"target":"/below","anchor":{"text":"Label"},"direction":"BELOW","maxDistance":0.2},
                {"target":"/left","anchor":{"text":"Label"},"direction":"LEFT","maxDistance":0.2},
                {"target":"/above","anchor":{"text":"Label"},"direction":"ABOVE","maxDistance":0.2},
                {"target":"/self","anchor":{"text":"Label"},"direction":"SELF"}]}
                """));
        assertThat(result.issues()).isEmpty();
        assertThat(result.fields()).containsEntry("right", "R").containsEntry("below", "B")
                .containsEntry("left", "L").containsEntry("above", "A").containsEntry("self", "Label");
        var evidence = result.evidence().getFirst();
        assertThat(evidence.target()).isEqualTo("/right");
        assertThat(evidence.anchors().getFirst().blockId()).isEqualTo("anchor");
        assertThat(evidence.sources().getFirst().pageId()).isEqualTo("page");
        assertThat(evidence.sources().getFirst().providerPath()).isEqualTo("/native/right");
        assertThat(evidence.sources().getFirst().region()).isEqualTo(layout.pages().getFirst().blocks().get(1).region());
        assertThat(evidence.sources().getFirst().confidence()).isNull();
    }

    @Test
    void groupsRowsGeometricallyAndConcatenatesOnlySelectedRows() {
        var layout = layout(block("anchor", "Label", .1, .1), block("b", "second", .18, .3),
                block("c", "next", .15, .5), block("a", "first", .15, .301));
        var result = engine.extract(layout, json("""
                {"version":"v2","fields":[
                {"target":"/row","anchor":{"text":"Label"},"direction":"BELOW","maxDistance":0.5,"tolerance":0.05},
                {"target":"/lines","anchor":{"text":"Label"},"direction":"BELOW","maxDistance":0.5,"tolerance":0.02,
                 "multiline":true,"separator":"|","lineSeparator":";"}]}
                """));
        assertThat(result.fields()).containsEntry("row", "first second").containsEntry("lines", "first;next");
    }

    @Test
    void honorsRepeatedAnchorPoliciesWithoutCrossingPages() {
        var layout = new OcrLayout(1, "test", List.of(page("one", List.of(block("a", "Label", .1, .1),
                block("v", "one", .3, .1))), page("two", List.of(block("a", "Label", .1, .1), block("v", "two", .3, .1)))));
        var result = engine.extract(layout, json("""
                {"version":"v2","fields":[
                {"target":"/error","anchor":{"text":"Label"}},
                {"target":"/first","anchor":{"text":"Label"},"repeat":"FIRST"},
                {"target":"/joined","anchor":{"text":"Label"},"repeat":"JOIN","lineSeparator":"|"}]}
                """));
        assertThat(result.fields()).doesNotContainKey("error").containsEntry("first", "one").containsEntry("joined", "one|two");
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("AMBIGUOUS_ANCHOR");
        assertThat(result.evidence().getLast().sources()).extracting(LayoutFieldExtractionEngine.SourceBlock::pageId)
                .containsExactly("one", "two");
    }

    @Test
    void supportsBoundedLiteralMatchModesWithoutRegexOrCaseGuessing() {
        var layout = layout(block("a", "prefix.* Label suffix", .1, .1));
        var result = engine.extract(layout, json("""
                {"version":"v2","fields":[
                {"target":"/exact","anchor":{"text":"prefix.* Label suffix","match":"EXACT"},"direction":"SELF"},
                {"target":"/contains","anchor":{"text":".* Label","match":"CONTAINS"},"direction":"SELF"},
                {"target":"/prefix","anchor":{"text":"prefix.*","match":"PREFIX"},"direction":"SELF"},
                {"target":"/case","anchor":{"text":"PREFIX","match":"PREFIX"},"direction":"SELF","required":true}]}
                """));
        assertThat(result.fields()).hasSize(3);
        assertThat(result.issues()).anySatisfy(issue -> {
            assertThat(issue.target()).isEqualTo("/case");
            assertThat(issue.code()).isEqualTo("REQUIRED_FIELD_MISSING");
            assertThat(issue.blocking()).isTrue();
        });
    }

    @Test
    void rejectsMissingGeometryForSpatialSelectionButRetainsUnknownSelfGeometry() {
        var unknown = new OcrLayout.Block("a", OcrLayout.BlockKind.TEXT, "Label", null, null, 0, "/native/a");
        var result = engine.extract(layout(unknown, block("b", "value", .3, .1)), json("""
                {"version":"v2","fields":[
                {"target":"/spatial","anchor":{"text":"Label"}},
                {"target":"/self","anchor":{"text":"Label"},"direction":"SELF"}]}
                """));
        assertThat(result.fields()).containsOnlyKeys("self");
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("MISSING_GEOMETRY");
        assertThat(result.evidence().getFirst().sources().getFirst().region()).isNull();
    }

    @Test
    void ignoresUnnormalizedDeskewedAndDistantCandidates() {
        var deskewed = new OcrLayout.Block("d", OcrLayout.BlockKind.TEXT, "unknown", null,
                OcrGeometry.polygon(OcrGeometry.rectangle(250, 100, 50, 30), OcrLayout.Frame.DESKEWED_IMAGE, 1000, 1000), 1, "/native/d");
        var result = engine.extract(layout(block("a", "Label", .1, .1), deskewed, block("b", "far", .8, .1)), json("""
                {"version":"v2","fields":[{"target":"/value","anchor":{"text":"Label"},"maxDistance":0.1,"required":true}]}
                """));
        assertThat(result.fields()).isEmpty();
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("REQUIRED_FIELD_MISSING");
    }

    @Test
    void keepsInputAndResultsImmutableAndDeterministic() {
        var layout = layout(block("a", "Label", .1, .1), block("b", "value", .3, .1));
        JsonNode rules = json("""
                {"version":"v2","fields":[{"target":"/value","anchor":{"text":"Label"}}]}
                """);
        String before = rules.toString();
        var result = engine.extract(layout, rules);
        assertThat(engine.extract(layout, rules)).isEqualTo(result);
        assertThat(rules.toString()).isEqualTo(before);
        assertThatThrownBy(() -> result.fields().put("/x", "bad")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.evidence().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> result.evidence().getFirst().sources().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMalformedAndOverlappingRulesBeforeEmittingAnyFields() {
        for (String rules : List.of("{}", "{\"version\":\"v2\",\"fields\":[]}",
                "{\"version\":\"v2\",\"fields\":[{\"target\":\"x\",\"anchor\":{\"text\":\"Label\"}}]}",
                "{\"version\":\"v2\",\"fields\":[{\"target\":\"/x\",\"anchor\":{\"text\":\"Label\"},\"maxDistance\":-1}]}",
                "{\"version\":\"v2\",\"fields\":[{\"target\":\"/x\",\"anchor\":{\"text\":\"Label\",\"match\":\"REGEX\"}}]}",
                "{\"version\":\"v2\",\"fields\":[{\"target\":\"/x\",\"anchor\":{\"text\":\"Label\"},\"script\":\"run()\"}]}",
                "{\"version\":\"v2\",\"fields\":[{\"target\":\"/x\",\"anchor\":{\"text\":\"Label\"}},{\"target\":\"/x/y\",\"anchor\":{\"text\":\"Label\"}}]}")) {
            var result = engine.extract(layout(block("a", "Label", .1, .1)), json(rules));
            assertThat(result.fields()).isEmpty();
            assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("INVALID_RULES");
        }
    }

    @Test
    void enforcesFieldBlockAndStringBudgetsWithoutPartialResults() {
        var rules = mapper.createObjectNode().put("version", "v2");
        var fields = rules.putArray("fields");
        for (int i = 0; i < 129; i++) fields.addObject().put("target", "/v" + i).putObject("anchor").put("text", "Label");
        assertBudget(engine.extract(layout(block("a", "Label", .1, .1)), rules));
        List<OcrLayout.Block> blocks = new ArrayList<>();
        for (int i = 0; i < 10_001; i++) blocks.add(block("b" + i, "x", .1, .1));
        JsonNode single = json("{\"version\":\"v2\",\"fields\":[{\"target\":\"/x\",\"anchor\":{\"text\":\"Label\"}}]}");
        assertBudget(engine.extract(new OcrLayout(1, "test", List.of(page("page", blocks))), single));
        assertBudget(engine.extract(layout(block("a", "x".repeat(32_769), .1, .1)), single));
    }

    @Test
    void derivesNormalizedInputCoordinatesAtAnyResolutionAndHonorsInclusiveBounds() {
        var anchor = new OcrLayout.Block("a", OcrLayout.BlockKind.TEXT, "Label", .9,
                OcrGeometry.polygon(OcrGeometry.rectangle(200, 100, 100, 30), OcrLayout.Frame.INPUT_IMAGE, null, null),
                0, "/native/a");
        var value = new OcrLayout.Block("b", OcrLayout.BlockKind.TEXT, "value", .8,
                OcrGeometry.polygon(OcrGeometry.rectangle(700, 140, 100, 30), OcrLayout.Frame.INPUT_IMAGE, null, null),
                1, "/native/b");
        var layout = new OcrLayout(1, "test", List.of(new OcrLayout.Page("p", 2000, 1000, null,
                List.of(anchor, value), List.of(), List.of())));
        var result = engine.extract(layout, json("""
                {"version":"v2","fields":[
                {"target":"/boundary","anchor":{"text":"Label"},"maxDistance":0.2,"tolerance":0.01},
                {"target":"/distance","anchor":{"text":"Label"},"maxDistance":0.199,"tolerance":0.01},
                {"target":"/alignment","anchor":{"text":"Label"},"maxDistance":0.2,"tolerance":0.009}]}
                """));
        assertThat(result.fields()).containsOnlyKeys("boundary").containsEntry("boundary", "value");
        assertThat(result.issues()).hasSize(2).allSatisfy(issue -> assertThat(issue.blocking()).isFalse());
        assertThat(result.evidence().getFirst().sources().getFirst().region().normalizedPolygon()).isEmpty();
        assertThat(result.evidence().getFirst().sources().getFirst().confidence()).isEqualTo(.8);
    }

    @Test
    void enforcesWorkAndAggregateOutputBudgets() {
        List<OcrLayout.Block> blocks = new ArrayList<>();
        for (int i = 0; i < 3000; i++) blocks.add(block("a" + i, "Label", .1, .1));
        var joined = json("""
                {"version":"v2","fields":[{"target":"/x","anchor":{"text":"Label"},"repeat":"JOIN"}]}
                """);
        assertBudget(engine.extract(new OcrLayout(1, "test", List.of(page("p", blocks))), joined));
        var rules = mapper.createObjectNode().put("version", "v2");
        var fields = rules.putArray("fields");
        for (int i = 0; i < 9; i++) {
            fields.addObject().put("target", "/value" + i).put("direction", "SELF")
                    .putObject("anchor").put("text", "Label").put("match", "PREFIX");
        }
        assertBudget(engine.extract(layout(block("a", "Label" + "x".repeat(32_763), .1, .1)), rules));
    }

    @Test
    void enforcesRuleTreeDepthAndTextBudgets() {
        var deep = mapper.createObjectNode();
        var current = deep;
        for (int i = 0; i < 18; i++) current = current.putObject("nested");
        assertBudget(engine.extract(layout(), deep));
        assertBudget(engine.extract(layout(), mapper.createObjectNode().put("text", "x".repeat(65_537))));
        var huge = mapper.createObjectNode().putArray("nested");
        for (int i = 0; i < 5001; i++) huge.add(1);
        assertBudget(engine.extract(layout(), huge));
    }

    private static void assertBudget(LayoutFieldExtractionEngine.Result result) {
        assertThat(result.fields()).isEmpty();
        assertThat(result.evidence()).isEmpty();
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("BUDGET_EXCEEDED");
    }

    private JsonNode json(String value) { return mapper.readTree(value); }

    private static OcrLayout layout(OcrLayout.Block... blocks) {
        return new OcrLayout(1, "test", List.of(page("page", List.of(blocks))));
    }

    private static OcrLayout.Page page(String id, List<OcrLayout.Block> blocks) {
        return new OcrLayout.Page(id, 1000, 1000, null, blocks, List.of(), List.of());
    }

    private static OcrLayout.Block block(String id, String text, double x, double y) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, null,
                OcrGeometry.polygon(OcrGeometry.rectangle(x * 1000, y * 1000, 50, 30), OcrLayout.Frame.INPUT_IMAGE, 1000, 1000),
                0, "/native/" + id);
    }
}
