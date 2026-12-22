package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LayoutCompositionTest {
    private final JsonMapper mapper = new JsonMapper();
    private final LayoutFieldExtractionEngine engine = new LayoutFieldExtractionEngine();

    @Test
    void rejectsOldVersionExplicitly() {
        var result = extract(List.of(), """
                {"version":"v1","fields":[{"target":"/value","anchor":{"text":"Label"},"direction":"SELF"}]}
                """);
        assertThat(result.fields()).isEmpty();
        assertThat(result.issues()).singleElement().satisfies(issue -> {
            assertThat(issue.code()).isEqualTo("INVALID_RULES");
            assertThat(issue.message()).contains("version");
        });
    }

    @Test
    void slicesSeveralLiteralKvPairsInOneActualBlock() {
        var result = extract(List.of(block("kv", "Code: A-17 Total： -20.50 End", .1, .1)), """
                {"version":"v2","fields":[
                  {"target":"/code","anchor":{"text":"Code","match":"PREFIX"},"direction":"SELF",
                   "value":{"selection":"AFTER_ANCHOR","delimiter":":","endBefore":["Total："],"trim":true}},
                  {"target":"/total","anchor":{"text":"Total","match":"CONTAINS"},"direction":"SELF",
                   "value":{"selection":"AFTER_ANCHOR","delimiter":"：","endBefore":["End"],"trim":true}}]}
                """);
        assertThat(result.issues()).isEmpty();
        assertThat(fields(result).at("/code").stringValue()).isEqualTo("A-17");
        assertThat(fields(result).at("/total").stringValue()).isEqualTo("-20.50");
        assertThat(result.evidence()).hasSize(2).allSatisfy(e -> {
            assertThat(e.sources()).singleElement().satisfies(s -> assertThat(s.providerPath()).isEqualTo("/native/kv"));
        });
    }

    @Test
    void combinesOnlyOrderedAdjacentAlignedAnchorFragmentsAndKeepsEverySource() {
        var result = extract(List.of(block("a", "Record", .1, .1), block("b", "Code", .18, .1),
                block("v", "R7", .3, .1)), """
                {"version":"v2","fields":[{"target":"/code",
                 "anchor":{"fragments":["Record","Code"],"maxGap":0.04,"tolerance":0.01},"maxDistance":0.2}]}
                """);
        assertThat(result.issues()).isEmpty();
        assertThat(fields(result).at("/code").stringValue()).isEqualTo("R7");
        assertThat(result.evidence().getFirst().anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactly("a", "b");
        var interrupted = extract(List.of(block("a", "Record", .1, .1), block("x", "other", .16, .1),
                block("b", "Code", .22, .1), block("v", "R7", .3, .1)), """
                {"version":"v2","fields":[{"target":"/code","required":true,
                 "anchor":{"fragments":["Record","Code"],"maxGap":0.1,"tolerance":0.01}}]}
                """);
        assertThat(interrupted.fields()).isEmpty();
    }

    @Test
    void producesRepeatedStructuredRowsAndExactCellPointersWithoutMixingPages() {
        var one = page("one", List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1),
                block("c1", "A", .1, .2), block("a1", "10", .5, .2),
                block("c2", "B", .1, .3), block("a2", "-2", .5, .3), block("end", "Stop", .1, .4),
                block("noise", "NO", .1, .5)));
        var two = page("two", List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1),
                block("c1", "C", .1, .2), block("a1", "7", .5, .2)));
        var result = engine.extract(new OcrLayout(1, "test", List.of(one, two)), tableRules());
        assertThat(result.issues()).isEmpty();
        assertThat(fields(result).at("/items").size()).isEqualTo(3);
        assertThat(fields(result).at("/items/0/code").stringValue()).isEqualTo("A");
        assertThat(fields(result).at("/items/1/amount").stringValue()).isEqualTo("-2");
        assertThat(fields(result).at("/items/2/code").stringValue()).isEqualTo("C");
        assertThat(result.evidence()).extracting(LayoutFieldExtractionEngine.FieldEvidence::target)
                .containsExactly("/items/0/code", "/items/0/amount", "/items/1/code", "/items/1/amount", "/items/2/code", "/items/2/amount");
        assertThat(result.evidence().getLast().sources()).singleElement()
                .satisfies(source -> assertThat(source.pageId()).isEqualTo("two"));
        assertThatThrownBy(() -> ((List<?>) (Object) result.fields().get("items")).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> ((Map<?, ?>) ((List<?>) (Object) result.fields().get("items")).getFirst()).clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsMissingAmbiguousOverlappingOrCrossPageHeadersAndMissingRequiredCells() {
        for (var blocks : List.of(
                List.of(block("hc", "Code", .1, .1), block("c", "A", .1, .2)),
                List.of(block("hc", "Code", .1, .1), block("hc2", "Code", .2, .1), block("ha", "Amount", .5, .1)),
                List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .12, .1)),
                List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1), block("c", "A", .1, .2)))) {
            var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", blocks))), tableRules());
            assertThat(result.issues()).anySatisfy(issue -> assertThat(issue.blocking()).isTrue());
            assertThat(result.fields()).isEmpty();
            assertThat(result.evidence()).isEmpty();
        }
        var split = engine.extract(new OcrLayout(1, "test", List.of(
                page("one", List.of(block("hc", "Code", .1, .1))),
                page("two", List.of(block("ha", "Amount", .5, .1))))), tableRules());
        assertThat(split.fields()).isEmpty();
        assertThat(split.issues()).anySatisfy(issue -> assertThat(issue.code()).isEqualTo("MISSING_TABLE_HEADER"));
    }

    @Test
    void rejectsTableLimitsTargetOverlapUnsafeMetadataAndNonAdjacentAnchors() {
        var blocks = List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1),
                block("c1", "A", .1, .2), block("a1", "10", .5, .2), block("c2", "B", .1, .3), block("a2", "2", .5, .3));
        JsonNode limited = tableRules().deepCopy();
        ((tools.jackson.databind.node.ObjectNode) limited.path("tables").path(0)).put("maxRows", 1);
        var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", blocks))), limited);
        assertThat(result.fields()).isEmpty();
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("BUDGET_EXCEEDED");
        for (String target : List.of("/items/extra", "/ocrSource", "/fieldEvidence/a")) {
            JsonNode rules = tableRules().deepCopy();
            ((tools.jackson.databind.node.ObjectNode) rules).putArray("fields").addObject().put("target", target)
                    .put("direction", "SELF").putObject("anchor").put("text", "Code");
            var invalid = engine.extract(new OcrLayout(1, "test", List.of(page("p", blocks))), rules);
            assertThat(invalid.fields()).isEmpty();
            assertThat(invalid.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("INVALID_RULES");
        }
    }

    @Test
    void tableRejectsCoordinatesOutsideOriginalInputAndMissingGeometry() {
        var missing = new OcrLayout.Block("ha", OcrLayout.BlockKind.TEXT, "Amount", null, null, 0, "/native/ha");
        var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", List.of(block("hc", "Code", .1, .1), missing)))), tableRules());
        assertThat(result.issues()).anySatisfy(issue -> assertThat(issue.code()).isEqualTo("MISSING_GEOMETRY"));
        var invalid = new OcrLayout.Block("ha", OcrLayout.BlockKind.TEXT, "Amount", null,
                OcrGeometry.polygon(OcrGeometry.rectangle(-5, 100, 50, 30), OcrLayout.Frame.INPUT_IMAGE, 1000, 1000), 0, "/native/ha");
        assertThat(engine.extract(new OcrLayout(1, "test", List.of(page("p", List.of(block("hc", "Code", .1, .1), invalid)))), tableRules()).issues())
                .anySatisfy(issue -> assertThat(issue.code()).isEqualTo("MISSING_GEOMETRY"));
    }

    @Test
    void rejectsMalformedNativePointersInsteadOfPublishingUnreplayableEvidence() {
        var block = new OcrLayout.Block("a", OcrLayout.BlockKind.TEXT, "Label", null, null, 0, "/native/~2");
        var result = extract(List.of(block), """
                {"version":"v2","fields":[{"target":"/x","anchor":{"text":"Label"},"direction":"SELF"}]}
                """);
        assertThat(result.fields()).isEmpty();
        assertThat(result.evidence()).isEmpty();
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("INVALID_SOURCE_PATH");
    }

    @Test
    void neverComposesAnchorFragmentsAcrossPagesOrInReverseOrderOrOutsideGap() {
        String rules = """
                {"version":"v2","fields":[{"target":"/code","required":true,
                 "anchor":{"fragments":["Record","Code"],"maxGap":0.04,"tolerance":0.01}}]}
                """;
        for (var pages : List.of(
                List.of(page("a", List.of(block("a", "Record", .1, .1))), page("b", List.of(block("b", "Code", .18, .1)))),
                List.of(page("a", List.of(block("a", "Record", .18, .1), block("b", "Code", .1, .1)))),
                List.of(page("a", List.of(block("a", "Record", .1, .1), block("b", "Code", .3, .1)))),
                List.of(page("a", List.of(block("a", "Record", .1, .1), block("b", "Code", .18, .2)))))) {
            var result = engine.extract(new OcrLayout(1, "test", pages), mapper.readTree(rules));
            assertThat(result.fields()).isEmpty();
            assertThat(result.evidence()).isEmpty();
            assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("REQUIRED_FIELD_MISSING");
        }
    }

    @Test
    void includesEveryActualColumnAndStopBoundaryInCellProvenance() {
        var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", List.of(
                block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1),
                block("c", "A", .1, .2), block("a", "10", .5, .2), block("stop", "Stop", .1, .3))))), tableRules());
        assertThat(result.issues()).isEmpty();
        assertThat(result.evidence().getFirst().anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactly("hc", "ha", "stop");
    }

    @Test
    void validatesTheNativePointerOfATerminatorEvenWhenItIsNotAnOutputCell() {
        var stop = new OcrLayout.Block("stop", OcrLayout.BlockKind.TEXT, "Stop", null,
                block("geometry", "unused", .1, .3).region(), 0, "/native/~2");
        var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", List.of(
                block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1),
                block("c", "A", .1, .2), block("a", "10", .5, .2), stop)))), tableRules());
        assertThat(result.fields()).isEmpty();
        assertThat(result.evidence()).isEmpty();
        assertThat(result.issues()).extracting(LayoutFieldExtractionEngine.Issue::code).containsExactly("INVALID_SOURCE_PATH");
    }

    @Test
    void keepsHeaderProvenanceForAnEmptyStructuredTable() {
        var result = engine.extract(new OcrLayout(1, "test", List.of(page("p", List.of(
                block("hc", "Code", .1, .1), block("ha", "Amount", .5, .1))))), tableRules());
        assertThat(result.issues()).isEmpty();
        assertThat(fields(result).at("/items").isArray()).isTrue();
        assertThat(fields(result).at("/items").isEmpty()).isTrue();
        assertThat(result.evidence()).singleElement().satisfies(item -> {
            assertThat(item.target()).isEqualTo("/items");
            assertThat(item.anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId).containsExactly("hc", "ha");
            assertThat(item.sources()).isEmpty();
        });
    }

    private JsonNode tableRules() {
        return mapper.readTree("""
                {"version":"v2","tables":[{"target":"/items","rowTolerance":0.01,"maxRows":20,"maxDistance":0.8,
                  "stopAnchor":{"text":"Stop"},"columns":[
                   {"target":"/code","anchor":{"text":"Code"},"required":true},
                   {"target":"/amount","anchor":{"text":"Amount"},"required":true}]}]}
                """);
    }

    private LayoutFieldExtractionEngine.Result extract(List<OcrLayout.Block> blocks, String rules) {
        return engine.extract(new OcrLayout(1, "test", List.of(page("p", blocks))), mapper.readTree(rules));
    }
    private JsonNode fields(LayoutFieldExtractionEngine.Result result) { return mapper.valueToTree(result.fields()); }
    private static OcrLayout.Page page(String id, List<OcrLayout.Block> blocks) {
        return new OcrLayout.Page(id, 1000, 1000, null, blocks, List.of(), List.of());
    }
    private static OcrLayout.Block block(String id, String text, double x, double y) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, null,
                OcrGeometry.polygon(OcrGeometry.rectangle(x * 1000, y * 1000, 50, 30), OcrLayout.Frame.INPUT_IMAGE, 1000, 1000),
                0, "/native/" + id);
    }
}
