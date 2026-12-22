package io.saasforge.fileparsing.core.transform;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseAggregationRegressionTest {
    private final JsonMapper mapper = new JsonMapper();
    private final FileParseTransformEngine engine = new FileParseTransformEngine(mapper);
    private JsonNode json(String value) { return mapper.readTree(value); }

    @Test void identicalPagesRetainRepeatedRowsWhenAppendIsRequested() {
        var page = json("{\"nested\":{\"items\":[1]},\"table\":{\"columns\":[\"a\"],\"rows\":[[1]]}}");
        var result = engine.aggregate(List.of(page, page), json("""
                {"version":"1","arrayPolicy":"APPEND","tables":[{"path":"/table","header":"/columns","rows":"/rows"}]}
                """));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().at("/nested/items")).isEqualTo(json("[1,1]"));
        assertThat(result.value().at("/table/rows")).isEqualTo(json("[[1],[1]]"));
    }

    @Test void conflictTraceRetainsTheValueAtItsIncomingSourcePointer() {
        for (String policy : List.of("FIRST", "LAST", "ERROR")) {
            var result = engine.aggregate(List.of(json("{\"x\":1}"), json("{\"x\":2}")),
                    json("{\"version\":\"1\",\"conflictPolicy\":\"" + policy + "\"}"));
            assertThat(result.transformations()).anySatisfy(trace -> {
                assertThat(trace.sourcePointer()).isEqualTo("/1/x");
                assertThat(trace.before().intValue()).isEqualTo(2);
                assertThat(trace.after().intValue()).isEqualTo(policy.equals("LAST") ? 2 : 1);
            });
        }
    }

    @Test void laterTableMetadataUsesNormalDeduplicationAndHasSourceTrace() {
        var result = engine.aggregate(List.of(json("{\"table\":{\"columns\":[\"a\"],\"rows\":[[1]]}}"),
                json("{\"table\":{\"columns\":[\"a\"],\"rows\":[[2]],\"tags\":[1,1],\"label\":\"second\"}}")),
                json("{\"version\":\"1\",\"tables\":[{\"path\":\"/table\",\"header\":\"/columns\",\"rows\":\"/rows\"}]}"));
        assertThat(result.value().at("/table/tags")).isEqualTo(json("[1]"));
        assertThat(result.transformations()).anySatisfy(trace -> {
            assertThat(trace.sourcePointer()).isEqualTo("/1/table/tags");
            assertThat(trace.before()).isEqualTo(json("[1,1]"));
        }).anySatisfy(trace -> assertThat(trace.sourcePointer()).isEqualTo("/1/table/label"));
    }

    @Test void objectKeyOrderCannotChangeAggregateTracesOrConflictEvidence() {
        var rules = json("{\"version\":\"1\",\"arrayPolicy\":\"APPEND\"}");
        var first = json("{\"warnings\":[],\"pages\":[\"first\"],\"details\":{\"z\":1,\"a\":2}}");
        var second = json("{\"warnings\":[],\"pages\":[\"second\"],\"details\":{\"z\":3,\"a\":4}}");
        var result = engine.aggregate(List.of(first, second), rules);
        var reordered = engine.aggregate(List.of(
                json("{\"details\":{\"a\":2,\"z\":1},\"pages\":[\"first\"],\"warnings\":[]}"),
                json("{\"details\":{\"a\":4,\"z\":3},\"pages\":[\"second\"],\"warnings\":[]}")), rules);

        assertThat(result.transformations()).extracting(FileParseTransformEngine.Trace::sourcePointer)
                .containsExactly("/0/details", "/0/pages", "/0/warnings", "/1/details/a", "/1/details/z", "/1/pages", "/1/warnings");
        assertThat(result.problems()).extracting(FileParseTransformEngine.Problem::path)
                .containsExactly("/details/a", "/details/z");
        assertThat(result.value().path("pages")).isEqualTo(json("[\"first\",\"second\"]"));
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(mapper.valueToTree(result)))
                .isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(mapper.valueToTree(reordered)));
    }

    @Test void tableMetadataTraceOrderSurvivesObjectKeyReordering() {
        var rules = json("{\"version\":\"1\",\"tables\":[{\"path\":\"/table\",\"header\":\"/columns\",\"rows\":\"/rows\"}]}");
        var first = json("{\"table\":{\"columns\":[\"a\"],\"rows\":[[1]]}}");
        var result = engine.aggregate(List.of(first,
                json("{\"table\":{\"columns\":[\"a\"],\"rows\":[[2]],\"zeta\":2,\"alpha\":1}}")), rules);
        var reordered = engine.aggregate(List.of(first,
                json("{\"table\":{\"alpha\":1,\"zeta\":2,\"rows\":[[2]],\"columns\":[\"a\"]}}")), rules);

        assertThat(result.transformations()).extracting(FileParseTransformEngine.Trace::sourcePointer)
                .containsExactly("/0/table", "/1/table/rows", "/1/table/alpha", "/1/table/zeta");
        assertThat(result.value().at("/table/rows")).isEqualTo(json("[[1],[2]]"));
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(mapper.valueToTree(result)))
                .isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.toCanonicalString(mapper.valueToTree(reordered)));
    }
}
