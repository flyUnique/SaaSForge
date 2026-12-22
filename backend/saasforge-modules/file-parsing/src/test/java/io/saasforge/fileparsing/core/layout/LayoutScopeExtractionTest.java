package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LayoutScopeExtractionTest {
    private final JsonMapper mapper = new JsonMapper();
    private final LayoutFieldExtractionEngine engine = new LayoutFieldExtractionEngine();
    private static final String LEFT = """
            {"rectangle":{"x":0,"y":0,"width":0.5,"height":1}}
            """;

    @Test
    void distinguishesIdenticalLabelsInsideTwoRectangles() {
        var result = extract(duplicateBlocks(), fields(
                field("/a/code", LEFT), field("/b/code", """
                        {"rectangle":{"x":0.5,"y":0,"width":0.5,"height":1}}
                        """)));
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).at("/a/code").stringValue()).isEqualTo("A");
        assertThat(json(result).at("/b/code").stringValue()).isEqualTo("B");
        assertThat(result.evidence().getFirst().sources()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactly("a-value");
        JsonNode evidence = mapper.valueToTree(result.evidence().getFirst());
        assertThat(evidence.path("scope").get(0).path("mode").stringValue()).isEqualTo("RECTANGLE");
        assertThat(evidence.path("scope").get(0).path("bounds").path("right").doubleValue()).isEqualTo(.5);
    }

    @Test
    void usesRealUniqueTitleAndItsRelativeAreaAsEvidence() {
        var blocks = List.of(block("title-a", "Section A", .1, .1), block("a-label", "Code", .1, .2),
                block("a-value", "A", .2, .2), block("title-b", "Section B", .6, .1),
                block("b-label", "Code", .6, .2), block("b-value", "B", .7, .2));
        var result = extract(blocks, fields(field("/code", relative("Section A", .35))));
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("code").stringValue()).isEqualTo("A");
        assertThat(result.evidence().getFirst().anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactlyInAnyOrder("title-a", "a-label");
        assertThat(result.evidence().getFirst().sources()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactly("a-value");
    }

    @Test
    void supportsOrderedCompositeTitleWithoutInventingSourceBlocks() {
        var result = extract(List.of(block("s", "Section", .1, .1), block("a", "A", .17, .1),
                block("label", "Code", .1, .2), block("value", "A7", .2, .2)), fields(field("/code", """
                {"anchor":{"fragments":["Section","A"],"maxGap":0.04},
                 "offset":{"x":0,"y":0,"width":0.35,"height":0.4}}
                """)));
        assertThat(result.issues()).isEmpty();
        assertThat(result.evidence().getFirst().anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::providerPath)
                .containsExactlyInAnyOrder("/native/s", "/native/a", "/native/label");
    }

    @Test
    void scopesSameBlockKvAndKeepsOnlyActualValueBlock() {
        var result = extract(List.of(block("a", "Code: A", .1, .2), block("b", "Code: B", .6, .2)), """
                {"version":"v2","fields":[{"target":"/code","anchor":{"text":"Code","match":"PREFIX"},
                 "direction":"SELF","required":true,"value":{"selection":"AFTER_ANCHOR","delimiter":":","trim":true},
                 "scope":{"rectangle":{"x":0,"y":0,"width":0.5,"height":1}}}]}
                """);
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("code").stringValue()).isEqualTo("A");
        assertThat(result.evidence().getFirst().sources()).singleElement().satisfies(s -> assertThat(s.blockId()).isEqualTo("a"));
    }

    @Test
    void scopesRepeatedTablesWithIdenticalHeaders() {
        var blocks = List.of(block("ac", "Code", .1, .1), block("aa", "Amount", .3, .1),
                block("avc", "A", .1, .2), block("ava", "10", .3, .2),
                block("bc", "Code", .6, .1), block("ba", "Amount", .8, .1),
                block("bvc", "B", .6, .2), block("bva", "20", .8, .2));
        var result = extract(blocks, """
                {"version":"v2","tables":[{"target":"/items","maxRows":5,
                 "scope":{"rectangle":{"x":0,"y":0,"width":0.5,"height":1}},
                 "columns":[{"target":"/code","anchor":{"text":"Code"}},{"target":"/amount","anchor":{"text":"Amount"}}]}]}
                """);
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).at("/items/0/code").stringValue()).isEqualTo("A");
        assertThat(json(result).path("items").size()).isEqualTo(1);
        assertThat(result.evidence()).extracting(LayoutFieldExtractionEngine.FieldEvidence::target)
                .containsExactly("/items/0/code", "/items/0/amount");
        assertThat(mapper.valueToTree(result.evidence().getFirst()).path("scope").size()).isEqualTo(1);
    }

    @Test
    void resolvesRelativeTitlesSeparatelyOnEachPage() {
        var layout = new OcrLayout(1, "fixture", List.of(
                page("one", List.of(block("title", "Section", .1, .1), block("label", "Code", .1, .2), block("value", "A", .2, .2))),
                page("two", List.of(block("title", "Section", .6, .1), block("label", "Code", .6, .2), block("value", "B", .7, .2)))));
        var rules = mapper.readTree(fields(field("/code", relative("Section", .35)).replace("\"required\":true", "\"required\":true,\"repeat\":\"JOIN\"")));
        var result = engine.extract(layout, rules);
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("code").stringValue()).isEqualTo("A\nB");
        assertThat(result.evidence().getFirst().sources()).extracting(LayoutFieldExtractionEngine.SourceBlock::pageId)
                .containsExactly("one", "two");
        assertThat(mapper.valueToTree(result.evidence().getFirst()).path("scope").size()).isEqualTo(2);
    }

    @Test
    void reportsMissingTitleAccordingToFieldRequirement() {
        var required = extract(duplicateBlocks(), fields(field("/code", relative("Missing", .3))));
        assertIssue(required, "REQUIRED_FIELD_MISSING", true);
        var optional = extract(duplicateBlocks(), fields(field("/code", relative("Missing", .3)).replace("\"required\":true", "\"required\":false")));
        assertIssue(optional, "FIELD_NOT_FOUND", false);
    }

    @Test
    void refusesAmbiguousScopeTitleEvenWhenFieldRepeatIsFirst() {
        var result = extract(List.of(block("t1", "Section", .1, .1), block("t2", "Section", .6, .1),
                block("label", "Code", .1, .2), block("value", "A", .2, .2)),
                fields(field("/code", relative("Section", .3)).replace("\"required\":true", "\"required\":true,\"repeat\":\"FIRST\"")));
        assertIssue(result, "AMBIGUOUS_SCOPE_ANCHOR", true);
    }

    @Test
    void refusesUnknownGeometryAnywhereOnScopedPageAndPreservesUnscopedBehavior() {
        var unknown = new OcrLayout.Block("unknown", OcrLayout.BlockKind.TEXT, "footer", null, null, 0, "/native/footer");
        var blocks = List.of(block("label", "Code", .1, .2), block("value", "A", .2, .2), unknown);
        assertIssue(extract(blocks, fields(field("/code", LEFT))), "MISSING_GEOMETRY", true);
        var ordinary = extract(blocks, """
                {"version":"v2","fields":[{"target":"/code","anchor":{"text":"Code"},"required":true}]}
                """);
        assertThat(ordinary.issues()).isEmpty();
        assertThat(json(ordinary).path("code").stringValue()).isEqualTo("A");
        assertThat(mapper.valueToTree(ordinary.evidence().getFirst()).has("scope")).isFalse();
    }

    @Test
    void refusesCrossBoundaryFieldAnchorAndCandidateValue() {
        assertIssue(extract(List.of(block("label", "Code", .47, .2, .08), block("value", "A", .6, .2)),
                fields(field("/code", LEFT))), "SCOPE_BOUNDARY_CROSSING", true);
        assertIssue(extract(List.of(block("label", "Code", .35, .2), block("value", "A", .46, .2, .08)),
                fields(field("/code", LEFT))), "SCOPE_BOUNDARY_CROSSING", true);
    }

    @Test
    void ignoresUnrelatedCrossBoundaryParagraphRatherThanRejectingValidField() {
        var result = extract(List.of(block("label", "Code", .1, .2), block("value", "A", .2, .2),
                block("paragraph", "unrelated", .4, .8, .3)), fields(field("/code", LEFT)));
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("code").stringValue()).isEqualTo("A");
    }

    @Test
    void refusesComputedOutOfPageScopeWithoutClamping() {
        var result = extract(List.of(block("title", "Section", .8, .1), block("label", "Code", .8, .2)),
                fields(field("/code", relative("Section", .35))));
        assertIssue(result, "SCOPE_OUT_OF_BOUNDS", true);
    }

    @Test
    void rejectsInvalidMixedUnknownOrZeroAreaScopeRules() {
        for (var scope : List.of("""
                {"rectangle":{"x":0,"y":0,"width":0,"height":1}}
                """, """
                {"rectangle":{"x":0.9,"y":0,"width":0.5,"height":1}}
                """, """
                {"rectangle":{"x":0,"y":0,"width":0.5,"height":1},"unknown":1}
                """, """
                {"rectangle":{"x":0,"y":0,"width":0.5,"height":1},"anchor":{"text":"Section"},
                 "offset":{"x":0,"y":0,"width":0.5,"height":1}}
                """)) {
            assertIssue(extract(duplicateBlocks(), fields(field("/code", scope))), "INVALID_RULES", true);
        }
    }

    @Test
    void rejectsNonFiniteCoordinatesAsRulesRatherThanLeakingNumericExceptions() {
        var rules = mapper.readTree(fields(field("/code", LEFT)));
        ((tools.jackson.databind.node.ObjectNode) rules.at("/fields/0/scope/rectangle")).put("x", Double.NaN);
        var result = engine.extract(new OcrLayout(1, "fixture", List.of(page("p", duplicateBlocks()))), rules);
        assertIssue(result, "INVALID_RULES", true);
    }

    @Test
    void supportsSignedOffsetsAndKeepsTitleOutsideValueRectangleAsActualEvidence() {
        var result = extract(List.of(block("title", "Section", .5, .5), block("label", "Code", .1, .3),
                block("value", "A", .2, .3)), fields(field("/code", """
                {"anchor":{"text":"Section"},"offset":{"x":-0.4,"y":-0.3,"width":0.4,"height":0.3}}
                """)));
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("code").stringValue()).isEqualTo("A");
        assertThat(result.evidence().getFirst().anchors()).extracting(LayoutFieldExtractionEngine.SourceBlock::blockId)
                .containsExactlyInAnyOrder("title", "label");
    }

    @Test
    void keepsEmptyScopedTableHeaderAndScopeEvidence() {
        var result = extract(List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .3, .1)), table());
        assertThat(result.issues()).isEmpty();
        assertThat(json(result).path("items").isEmpty()).isTrue();
        assertThat(result.evidence()).singleElement().satisfies(e -> {
            assertThat(e.target()).isEqualTo("/items");
            assertThat(e.anchors()).hasSize(2);
            assertThat(e.sources()).isEmpty();
            assertThat(mapper.valueToTree(e).path("scope").size()).isEqualTo(1);
        });
    }

    @Test
    void refusesCrossBoundaryTableHeaderAndCell() {
        assertIssue(extract(List.of(block("hc", "Code", .47, .1, .08), block("ha", "Amount", .3, .1)), table()),
                "SCOPE_BOUNDARY_CROSSING", true);
        assertIssue(extract(List.of(block("hc", "Code", .1, .1), block("ha", "Amount", .3, .1),
                block("c", "A", .1, .2), block("a", "10", .46, .2, .08)), table()),
                "SCOPE_BOUNDARY_CROSSING", true);
    }

    @Test
    void refusesCrossPageTitleFragmentsAndInvalidTitleSourcePointers() {
        var split = new OcrLayout(1, "fixture", List.of(
                page("one", List.of(block("s", "Section", .1, .1), block("label", "Code", .1, .2), block("v", "A", .2, .2))),
                page("two", List.of(block("a", "A", .17, .1)))));
        assertIssue(engine.extract(split, mapper.readTree(fields(field("/code", """
                {"anchor":{"fragments":["Section","A"]},"offset":{"x":0,"y":0,"width":0.4,"height":0.4}}
                """)))), "REQUIRED_FIELD_MISSING", true);
        var title = block("title", "Section", .1, .1);
        assertThatThrownBy(() -> new OcrLayout.Block(title.id(), title.kind(), title.text(), title.confidence(), title.region(),
                title.readingOrder(), "not-a-pointer")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void chargesScopeSearchToTheExistingSharedWorkBudget() {
        var blocks = new java.util.ArrayList<OcrLayout.Block>();
        for (int i = 0; i < 6000; i++) blocks.add(block("b" + i, "filler", .1, .8));
        var rules = new java.util.ArrayList<String>();
        for (int i = 0; i < 128; i++) rules.add(field("/f" + i, LEFT).replace("\"Code\"", "\"Missing\"").replace("\"required\":true", "\"required\":false"));
        assertIssue(extract(blocks, fields(rules.toArray(String[]::new))), "BUDGET_EXCEEDED", true);
    }

    private static String table() {
        return """
                {"version":"v2","tables":[{"target":"/items","maxRows":5,
                 "scope":{"rectangle":{"x":0,"y":0,"width":0.5,"height":1}},
                 "columns":[{"target":"/code","anchor":{"text":"Code"}},{"target":"/amount","anchor":{"text":"Amount"}}]}]}
                """;
    }

    private void assertIssue(LayoutFieldExtractionEngine.Result result, String code, boolean blocking) {
        assertThat(result.fields()).isEmpty();
        assertThat(result.evidence()).isEmpty();
        assertThat(result.issues()).anySatisfy(issue -> {
            assertThat(issue.code()).isEqualTo(code);
            assertThat(issue.blocking()).isEqualTo(blocking);
        });
    }
    private JsonNode json(LayoutFieldExtractionEngine.Result result) { return mapper.valueToTree(result.fields()); }
    private LayoutFieldExtractionEngine.Result extract(List<OcrLayout.Block> blocks, String rules) {
        return engine.extract(new OcrLayout(1, "fixture", List.of(page("p", blocks))), mapper.readTree(rules));
    }
    private static String field(String target, String scope) {
        return "{\"target\":\"" + target + "\",\"anchor\":{\"text\":\"Code\"},\"required\":true,\"scope\":" + scope + "}";
    }
    private static String fields(String... entries) { return "{\"version\":\"v2\",\"fields\":[" + String.join(",", entries) + "]}"; }
    private static String relative(String text, double width) {
        return "{\"anchor\":{\"text\":\"" + text + "\"},\"offset\":{\"x\":0,\"y\":0,\"width\":" + width + ",\"height\":0.4}}";
    }
    private static List<OcrLayout.Block> duplicateBlocks() {
        return List.of(block("a-label", "Code", .1, .2), block("a-value", "A", .2, .2),
                block("b-label", "Code", .6, .2), block("b-value", "B", .7, .2));
    }
    private static OcrLayout.Page page(String id, List<OcrLayout.Block> blocks) {
        return new OcrLayout.Page(id, 1000, 1000, null, blocks, List.of(), List.of());
    }
    private static OcrLayout.Block block(String id, String text, double x, double y) { return block(id, text, x, y, .05); }
    private static OcrLayout.Block block(String id, String text, double x, double y, double width) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, null,
                OcrGeometry.polygon(OcrGeometry.rectangle(x * 1000, y * 1000, width * 1000, 30),
                        OcrLayout.Frame.INPUT_IMAGE, 1000, 1000), 0, "/native/" + id);
    }
}
