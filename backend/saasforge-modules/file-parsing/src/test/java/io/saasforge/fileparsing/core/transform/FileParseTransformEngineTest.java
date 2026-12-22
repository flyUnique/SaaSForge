package io.saasforge.fileparsing.core.transform;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FileParseTransformEngineTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();
    private final FileParseTransformEngine engine = new FileParseTransformEngine(mapper);

    @Test
    void cleanEvidenceIsStableAcrossObjectKeyOrderWhileArrayOrderRemainsSignificant() throws Exception {
        var beforeStorage = json("""
                {"textBlocks":[" 10 "," 20 "],"layout":{"z":" Z ","a":" A "}}
                """);
        var afterStorage = json("""
                {"layout":{"a":" A ","z":" Z "},"textBlocks":[" 10 "," 20 "]}
                """);
        var rules = json("{\"version\":\"1\",\"trim\":true,\"sourceRefs\":[\"artifact:101\"]}");
        var first = engine.clean(beforeStorage, rules);
        var replay = engine.clean(afterStorage, rules);
        assertThat(first.value()).isEqualTo(json("""
                {"layout":{"a":"A","z":"Z"},"textBlocks":["10","20"]}
                """));
        assertThat(first.transformations()).extracting(FileParseTransformEngine.Trace::sourcePointer)
                .containsExactly("/layout/a", "/layout/z", "/textBlocks/0", "/textBlocks/1");
        assertThat(first.transformations()).isEqualTo(replay.transformations());
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(first)))
                .isEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(replay)));
        var swapped = engine.clean(json("""
                {"layout":{"a":" A ","z":" Z "},"textBlocks":[" 20 "," 10 "]}
                """), rules);
        assertThat(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(swapped)))
                .isNotEqualTo(io.saasforge.fileparsing.core.crypto.CanonicalJson.sha256Hex(mapper.valueToTree(first)));
    }

    @Test
    void cleansRecursivelyAndDeduplicatesSemanticallyWithoutChangingSource() throws Exception {
        JsonNode source = json("""
                {"label":" A ","empty":" n/a ","rows":[{"x":1,"y":2},{"y":2.0,"x":1}," B "]}
                """);
        var result = engine.clean(source, json("""
                {"version":"v1","trim":true,"nullAliases":["n/a"],"deduplicateArrays":true,"sourceRefs":["artifact:1"]}
                """));
        assertThat(result.value()).isEqualTo(json("""
                {"label":"A","empty":null,"rows":[{"x":1,"y":2},"B"]}
                """));
        assertThat(source.path("label").asText()).isEqualTo(" A ");
        assertThat(result.problems()).isEmpty();
        assertThat(result.transformations()).anySatisfy(trace -> {
            assertThat(trace.sourcePointer()).isEqualTo("/label");
            assertThat(trace.targetPointer()).isEqualTo("/label");
            assertThat(trace.ruleVersion()).isEqualTo("v1");
            assertThat(trace.sourceRefs()).containsExactly("artifact:1");
            assertThat(trace.before().asText()).isEqualTo(" A ");
            assertThat(trace.after().asText()).isEqualTo("A");
        });
        assertThat(engine.clean(result.value(), json("""
                {"version":"v1","trim":true,"nullAliases":["n/a"],"deduplicateArrays":true}
                """)).transformations()).isEmpty();
    }

    @Test
    void mapsStrictDatesPreciseNumbersAliasesAndExplicitDefaults() throws Exception {
        var result = engine.map(json("""
                {"date":"2024/02/29","amount":"12345678901234567890.12345","count":"42","state":" ready "}
                """), json("""
                {"version":"v2","fields":[
                  {"source":"/date","target":"/output/date","type":"date","pattern":"uuuu/MM/dd"},
                  {"source":"/amount","target":"/output/value","type":"decimal","factor":"0.01"},
                  {"source":"/count","target":"/output/count","type":"integer"},
                  {"source":"/state","target":"/output/state","type":"enum","enum":["READY","WAIT"],"aliases":{"ready":"READY"}},
                  {"source":"/missing","target":"/output/tag","type":"string","default":"unknown"}]}
                """));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().at("/output/date").asText()).isEqualTo("2024-02-29");
        assertThat(result.value().at("/output/value").decimalValue()).isEqualByComparingTo(new BigDecimal("123456789012345678.9012345"));
        assertThat(result.value().at("/output/count").bigIntegerValue().toString()).isEqualTo("42");
        assertThat(result.value().at("/output/state").asText()).isEqualTo("READY");
        assertThat(result.value().at("/output/tag").asText()).isEqualTo("unknown");
        assertThat(result.transformations()).hasSize(5);
    }

    @Test
    void doesNotSilentlyCoerceInvalidInputsOrUseDefaultsForInvalidPresentValues() throws Exception {
        var result = engine.map(json("""
                {"date":"2023/02/29","amount":"1,234","count":"1.2","state":"mystery"}
                """), json("""
                {"version":"v1","fields":[
                  {"source":"/date","target":"/date","type":"date","pattern":"uuuu/MM/dd"},
                  {"source":"/amount","target":"/value","type":"decimal","default":0},
                  {"source":"/count","target":"/count","type":"integer"},
                  {"source":"/state","target":"/state","type":"enum","enum":["READY"]},
                  {"source":"/missing","target":"/missing","type":"string","required":true}]}
                """));
        assertThat(result.problems()).hasSize(5).allSatisfy(problem -> assertThat(problem.blocking()).isTrue());
        assertThat(result.value()).isEqualTo(json("{}"));
    }

    @Test
    void mapsArrayItemsWithConcretePointersAndKeepsOrder() throws Exception {
        var result = engine.map(json("""
                {"entries":[{"n":"12"},{"n":"7"}]}
                """), json("""
                {"version":"v1","fields":[{"source":"/entries","target":"/items","type":"array","items":{"fields":[
                  {"source":"/n","target":"/number","type":"integer"}]}}]}
                """));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().at("/items/0/number").asText()).isEqualTo("12");
        assertThat(result.value().at("/items/1/number").asText()).isEqualTo("7");
        assertThat(result.transformations()).anySatisfy(trace -> {
            assertThat(trace.sourcePointer()).isEqualTo("/entries/1/n");
            assertThat(trace.targetPointer()).isEqualTo("/items/1/number");
        });
    }

    @Test
    void aggregatesInInputOrderDeduplicatesAndContinuesCompatibleTables() throws Exception {
        var result = engine.aggregate(List.of(json("""
                {"z":"same","table":{"columns":["a","b"],"rows":[[1,2]]},"tags":["a"]}
                """), json("""
                {"a":1,"table":{"columns":["a","b"],"rows":[[1,2],[3,4]]},"tags":["a","b"]}
                """)), json("""
                {"version":"v1","tables":[{"path":"/table","header":"/columns","rows":"/rows","deduplicate":true}]}
                """));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().propertyNames()).containsExactly("table", "tags", "z", "a");
        assertThat(result.value().at("/table/rows")).isEqualTo(json("[[1,2],[3,4]]"));
        assertThat(result.value().at("/table/columns")).isEqualTo(json("[\"a\",\"b\"]"));
        assertThat(result.value().at("/tags")).isEqualTo(json("[\"a\",\"b\"]"));
        assertThat(result.transformations()).isNotEmpty();
    }

    @Test
    void blocksConflictingScalarsAndIncompatibleTableHeadersUnlessScalarPolicyIsExplicit() throws Exception {
        var sources = List.of(json("{\"value\":1,\"table\":{\"columns\":[\"a\"],\"rows\":[[1]]}}"),
                json("{\"value\":2,\"table\":{\"columns\":[\"b\"],\"rows\":[[2]]}}"));
        var rules = json("""
                {"version":"v1","tables":[{"path":"/table","header":"/columns","rows":"/rows"}]}
                """);
        var blocked = engine.aggregate(sources, rules);
        assertThat(blocked.problems()).extracting(FileParseTransformEngine.Problem::code)
                .containsExactly("TABLE_HEADER_CONFLICT", "AGGREGATION_CONFLICT");
        ((ObjectNode) rules).put("conflictPolicy", "LAST");
        var resolved = engine.aggregate(sources, rules);
        assertThat(resolved.value().path("value").intValue()).isEqualTo(2);
        assertThat(resolved.problems()).extracting(FileParseTransformEngine.Problem::code).containsExactly("TABLE_HEADER_CONFLICT");
    }

    @Test
    void resultAndTraceDefensivelyCopyMutableJson() throws Exception {
        var result = engine.clean(json("{\"x\":\" a \"}"), json("{\"version\":\"v1\",\"trim\":true}"));
        ((ObjectNode) result.value()).put("x", "mutated");
        assertThat(result.value().path("x").asText()).isEqualTo("a");
        var trace = result.transformations().getFirst();
        assertThat(trace.before().asText()).isEqualTo(" a ");
    }

    @Test
    void invalidRulesFailClosedWithStructuredProblems() throws Exception {
        for (String rules : List.of("{}", "{\"version\":\"v1\",\"trim\":\"yes\"}",
                "{\"version\":\"v1\",\"nullAliases\":[1]}")) {
            assertThat(engine.clean(json("{\"x\":\" a \"}"), json(rules)).problems()).isNotEmpty()
                    .allSatisfy(problem -> assertThat(problem.blocking()).isTrue());
        }
        var mapped = engine.map(json("{\"x\":1}"), json("""
                {"version":"v1","fields":[{"source":"x","target":"/x","type":"integer"}]}
                """));
        assertThat(mapped.problems()).isNotEmpty();
    }

    @Test
    void mapsEscapedPointersAndRejectsOverlappingTargets() throws Exception {
        var mapped = engine.map(json("{\"a/b\":{\"~key\":\"7\"}}"), json("""
                {"version":"v1","fields":[{"source":"/a~1b/~0key","target":"/out~1value","type":"integer"}]}
                """));
        assertThat(mapped.problems()).isEmpty();
        assertThat(mapped.value().path("out/value").asText()).isEqualTo("7");
        var overlapping = engine.map(json("{\"x\":1}"), json("""
                {"version":"v1","fields":[
                  {"source":"/x","target":"/out","type":"integer"},
                  {"source":"/x","target":"/out/child","type":"integer"}]}
                """));
        assertThat(overlapping.problems()).isNotEmpty();
    }

    @Test
    void rejectsMissingOrMismatchedTableShapeInsteadOfConcatenatingUnrelatedRows() throws Exception {
        var result = engine.aggregate(List.of(json("{\"table\":{\"rows\":[[1]]}}"),
                json("{\"table\":{\"rows\":[[2]]}}")), json("""
                {"version":"v1","tables":[{"path":"/table","header":"/columns","rows":"/rows"}]}
                """));
        assertThat(result.problems()).isNotEmpty().allSatisfy(problem -> assertThat(problem.blocking()).isTrue());
    }

    @Test
    void supportsWholeDocumentCopyAndExactIntegerAfterUnitConversion() throws Exception {
        var copied = engine.map(json("{\"a\":1}"), json("""
                {"version":"v1","fields":[{"source":"","target":"/document","type":"copy"}]}
                """));
        assertThat(copied.problems()).isEmpty();
        assertThat(copied.value().at("/document/a").asText()).isEqualTo("1");
        var integer = engine.map(json("{\"n\":\"1.20\"}"), json("""
                {"version":"v1","fields":[{"source":"/n","target":"/n","type":"integer","factor":"100"}]}
                """));
        assertThat(integer.problems()).isEmpty();
        assertThat(integer.value().path("n").asText()).isEqualTo("120");
    }

    @Test
    void traceCopiesNestedJsonAndDoesNotExposeMutableEvidenceReferences() throws Exception {
        ObjectNode original = (ObjectNode) json("{\"a\":[1]}");
        var refs = new java.util.ArrayList<>(List.of("artifact:1"));
        var trace = new FileParseTransformEngine.Trace("/a", "/b", "rule", "v1",
                FileParseTransformEngine.Operation.MAP, refs, original, original);
        original.put("a", "changed");
        refs.clear();
        ((ObjectNode) trace.before()).put("a", "changed again");
        ((ObjectNode) trace.after()).put("a", "changed again");
        assertThat(trace.before()).isEqualTo(json("{\"a\":[1]}"));
        assertThat(trace.after()).isEqualTo(json("{\"a\":[1]}"));
        assertThat(trace.sourceRefs()).containsExactly("artifact:1");
    }

    @Test
    void cleaningTraceKeepsOriginalSourceIndexAndFinalTargetIndexAfterDeduplication() throws Exception {
        var result = engine.clean(json("[\"a\",\"a\",\" b \"]"), json("""
                {"version":"v1","trim":true,"deduplicateArrays":true}
                """));
        assertThat(result.value()).isEqualTo(json("[\"a\",\"b\"]"));
        assertThat(result.transformations()).anySatisfy(trace -> {
            assertThat(trace.operation()).isEqualTo(FileParseTransformEngine.Operation.TRIM);
            assertThat(trace.sourcePointer()).isEqualTo("/2");
            assertThat(trace.targetPointer()).isEqualTo("/1");
        });
    }

    @Test
    void aggregationDeduplicatesArraysAlreadyPresentInTheFirstSource() throws Exception {
        var result = engine.aggregate(List.of(json("{\"values\":[1,1.0,2]}")), json("{\"version\":\"v1\"}"));
        assertThat(result.problems()).isEmpty();
        assertThat(result.value().path("values")).isEqualTo(json("[1,2]"));
        var appended = engine.aggregate(List.of(json("{\"values\":[1,1]}")),
                json("{\"version\":\"v1\",\"arrayPolicy\":\"APPEND\"}"));
        assertThat(appended.value().path("values")).hasSize(2);
    }

    private JsonNode json(String input) throws Exception {
        return mapper.readTree(input);
    }
}
