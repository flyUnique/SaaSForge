package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.LinkedHashMap;
import java.util.List;

/** Synthetic inputs shared by engine, adapter classification and durable fallback regressions. */
public final class LayoutProblemRegressionInputs {
    private LayoutProblemRegressionInputs() { }
    public record Case(OcrLayout layout, JsonNode rules, String hardCode) {
        public String nativePayload() {
            var values = new LinkedHashMap<String, String>();
            layout.pages().forEach(p -> p.blocks().forEach(b -> values.put(b.id(), b.text())));
            return new JsonMapper().writeValueAsString(java.util.Map.of("native", values));
        }
    }
    public static Case scope(boolean hardFirst) {
        var missing = page("missing", List.of(block("code", "Code", .1, .2, .05)));
        var invalid = page("invalid", List.of(block("title", "Section", .8, .1, .05)));
        return new Case(new OcrLayout(1, "fixture", hardFirst ? List.of(invalid, missing) : List.of(missing, invalid)),
                new JsonMapper().readTree("""
                {"version":"v2","fields":[{"target":"/value","anchor":{"text":"Code"},"required":true,
                 "scope":{"anchor":{"text":"Section"},"offset":{"x":0,"y":0,"width":0.35,"height":0.4}}}]}
                """), "SCOPE_OUT_OF_BOUNDS");
    }
    public static Case table(boolean hardFirst) {
        var blocks = List.of(block("code", "Code", .1, .1, .05), block("amount", "Amount", .3, .1, .05),
                block("missing", "A", .1, hardFirst ? .3 : .2, .05), block("crossing", "Cross", .2, hardFirst ? .2 : .3, .1));
        return new Case(new OcrLayout(1, "fixture", List.of(page("table", blocks))), new JsonMapper().readTree("""
                {"version":"v2","tables":[{"target":"/items","maxRows":5,
                 "columns":[{"target":"/code","anchor":{"text":"Code"}},{"target":"/amount","anchor":{"text":"Amount"}}]}]}
                """), "AMBIGUOUS_TABLE_CELL");
    }
    public static Case mixedScopeReasons() {
        var original = scope(false);
        var ambiguous = page("ambiguous", List.of(block("title-a", "Section", .1, .1, .05), block("title-b", "Section", .6, .1, .05)));
        return new Case(new OcrLayout(1, "fixture", List.of(original.layout().pages().getFirst(), ambiguous)),
                original.rules(), "AMBIGUOUS_SCOPE_ANCHOR");
    }
    private static OcrLayout.Page page(String id, List<OcrLayout.Block> blocks) {
        return new OcrLayout.Page(id, 1000, 1000, null, blocks, List.of(), List.of());
    }
    private static OcrLayout.Block block(String id, String text, double x, double y, double width) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, .99,
                OcrGeometry.polygon(OcrGeometry.rectangle(x * 1000, y * 1000, width * 1000, 30),
                        OcrLayout.Frame.INPUT_IMAGE, 1000, 1000), 0, "/native/" + id);
    }
}
