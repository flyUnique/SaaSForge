package io.saasforge.fileparsing.core.layout;

import io.saasforge.ocr.adapter.provider.OcrGeometry;
import io.saasforge.ocr.domain.OcrLayout;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.ArrayList;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class LayoutDiagnosticsTest {
    private final JsonMapper json = new JsonMapper();
    private final LayoutFieldExtractionEngine engine = new LayoutFieldExtractionEngine();

    @Test void recordsActualTitleAnchorScopeValueAndExcludedWithoutChangingValue() {
        var result = engine.extract(layout(List.of(block("title", "Title", .1, .1), block("label", "Label", .1, .3),
                block("value", "Value", .3, .3), block("outside", "Outside", .8, .8), block("wrong", "Wrong", .1, .5))), json.readTree("""
                {"version":"v2","fields":[{"target":"/value","anchor":{"text":"Label"},"maxDistance":0.3,
                  "scope":{"anchor":{"text":"Title"},"offset":{"x":0,"y":0.1,"width":0.5,"height":0.5}}}]}
                """));
        assertThat(result.fields()).containsEntry("value", "Value");
        var diagnostics = json.valueToTree(result).path("diagnostics");
        assertThat(values(diagnostics.path("entries"), "layer")).contains("TITLE", "ANCHOR", "SCOPE", "VALUE", "EXCLUDED");
        assertThat(values(diagnostics.path("entries"), "reason")).contains("OUTSIDE_SCOPE", "DIRECTION_DISTANCE");
        assertThat(values(diagnostics.path("entries"), "rulePath")).containsOnly("/fields/0");
    }

    @Test void boundsDiagnosticsPerRuleAndExecutionWithoutTruncatingExtraction() {
        var blocks = new ArrayList<OcrLayout.Block>(); blocks.add(block("label", "Label", .1, .1));
        for (int i = 0; i < 180; i++) blocks.add(block("outside" + i, "Other", .8, .8));
        var rules = json.createObjectNode().put("version", "v2"); var fields = rules.putArray("fields");
        for (int i = 0; i < 12; i++) fields.addObject().put("target", "/v" + i).put("direction", "SELF")
                .putObject("anchor").put("text", "Label");
        // Rectangle rejects 180 blocks while SELF extraction remains unchanged.
        fields.forEach(field -> ((tools.jackson.databind.node.ObjectNode)field).putObject("scope")
                .putObject("rectangle").put("x", 0).put("y", 0).put("width", .5).put("height", .5));
        var result = engine.extract(layout(blocks), rules);
        assertThat(result.fields()).hasSize(12);
        var diagnostics = json.valueToTree(result).path("diagnostics");
        assertThat(diagnostics.path("entries").size()).isEqualTo(1000);
        assertThat(diagnostics.path("truncated").booleanValue()).isTrue();
        assertThat(diagnostics.path("truncatedRules").size()).isEqualTo(12);
    }

    @Test void distinguishesAmbiguousDuplicateMissingAnchorAndUnknownGeometry() {
        var result = engine.extract(layout(List.of(block("one", "Label", .1, .1), block("two", "Label", .1, .3),
                new OcrLayout.Block("unknown", OcrLayout.BlockKind.TEXT, "Unknown", null, null, 0, "/native/unknown"))), json.readTree("""
                {"version":"v2","fields":[{"target":"/ambiguous","anchor":{"text":"Label"}},
                 {"target":"/first","anchor":{"text":"Label"},"direction":"SELF","repeat":"FIRST"},
                 {"target":"/missing","anchor":{"text":"Missing"}},
                 {"target":"/geometry","anchor":{"text":"Unknown"}}]}
                """));
        assertThat(result.fields()).containsOnlyKeys("first");
        var entries = json.valueToTree(result).path("diagnostics").path("entries");
        assertThat(values(entries, "reason")).contains("AMBIGUOUS_ANCHOR", "DUPLICATE", "MISSING_ANCHOR", "MISSING_GEOMETRY");
    }

    @Test void sharedExecutionLimitSpansPagesAndScopeCrossingUsesActualFailureBranch() {
        var blocks=new ArrayList<OcrLayout.Block>();
        for(int i=0;i<30;i++) blocks.add(block("b"+i,"Label",.1,.1));
        var rules=json.readTree("{\"version\":\"v2\",\"fields\":[{\"target\":\"/v\",\"anchor\":{\"text\":\"Label\"},\"direction\":\"SELF\",\"repeat\":\"JOIN\"}]}");
        var session=new LayoutDiagnostics.Session();
        var first=engine.extract(layout(blocks),rules,session); var second=engine.extract(layout(blocks),rules,session);
        assertThat(first.fields()).isEqualTo(second.fields());
        assertThat(first.diagnostics().entries().size()+second.diagnostics().entries().size()).isEqualTo(100);
        assertThat(second.diagnostics().truncated()).isTrue();
        var crossing=json.readTree("{\"version\":\"v2\",\"fields\":[{\"target\":\"/v\",\"anchor\":{\"text\":\"Label\"},\"direction\":\"SELF\",\"scope\":{\"rectangle\":{\"x\":0.12,\"y\":0,\"width\":0.5,\"height\":0.5}}}]}");
        assertThat(engine.extract(layout(List.of(block("crossing","Label",.1,.1))),crossing).diagnostics().entries()).anySatisfy(entry ->
                assertThat(entry.reason()).isEqualTo(LayoutDiagnostics.Reason.INTERSECTS_NOT_CONTAINED));
    }

    private static List<String> values(tools.jackson.databind.JsonNode entries, String key) {
        var result = new ArrayList<String>(); entries.forEach(entry -> result.add(entry.path(key).asText())); return result;
    }

    private static OcrLayout layout(List<OcrLayout.Block> blocks) {
        return new OcrLayout(1, "test", List.of(new OcrLayout.Page("page", 1000, 1000, null, blocks, List.of(), List.of())));
    }
    private static OcrLayout.Block block(String id, String text, double x, double y) {
        return new OcrLayout.Block(id, OcrLayout.BlockKind.TEXT, text, null,
                OcrGeometry.polygon(OcrGeometry.rectangle(x * 1000, y * 1000, 80, 40), OcrLayout.Frame.INPUT_IMAGE, 1000, 1000), 0, "/native/" + id);
    }
}
