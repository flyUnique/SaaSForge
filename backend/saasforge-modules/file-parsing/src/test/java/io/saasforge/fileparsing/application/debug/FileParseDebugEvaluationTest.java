package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugOutcome;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import io.saasforge.fileparsing.core.debug.FileParseGoldenComparator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class FileParseDebugEvaluationTest {
    private final JsonMapper json = new JsonMapper();
    private FileParseDebugOutcome outcome(String... values) {
        return new FileParseDebugOutcome("PARTIAL_DEBUG", java.util.Arrays.stream(values).map(value ->
                new FileParseDebugOutcome.Candidate("root", 42L, List.of(), json.readTree(value), json.createObjectNode())).toList(),
                List.of(), List.of(), new FileParseGoldenComparator.Counts(1, values.length));
    }
    @Test void literalValuesAreNotWrappedOrNormalized() {
        assertThat(FileParseDebugEvaluation.value(outcome("{\"amount\":1.20,\"id\":42}"))).isEqualTo(json.readTree("{\"amount\":1.20,\"id\":42}"));
        assertThat(FileParseDebugEvaluation.value(outcome("{\"x\":1}", "{\"x\":2}"))).isEqualTo(json.readTree("[{\"x\":1},{\"x\":2}]"));
        assertThat(FileParseDebugEvaluation.value(outcome())).isEqualTo(json.readTree("[]"));
    }
    @Test void candidateGoldenDecidesFailAndBaselineDifferencesRemainVisible() {
        var result = new FileParseDebugEvaluation(new FileParseGoldenComparator(), json).evaluate(json.readTree("{\"x\":2}"),
                FileParseGoldenAssertions.exact(), outcome("{\"x\":1}"), outcome("{\"x\":3}"));
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(result.diff().path("candidateGolden").path("status").asString()).isEqualTo("FAIL");
        assertThat(result.diff().path("baselineGolden").path("status").asString()).isEqualTo("FAIL");
        assertThat(result.diff().path("baselineCandidate").path("status").asString()).isEqualTo("FAIL");
    }
    @Test void envelopeIdsAreStringsButUserValuesStayNumeric() {
        var result=new FileParseDebugEvaluation(new FileParseGoldenComparator(),json).evaluate(json.readTree("{\"id\":42}"),
                FileParseGoldenAssertions.exact(),null,outcome("{\"id\":42}"));
        assertThat(result.output().at("/candidate/candidates/0/sourceGroupId").isString()).isTrue();
        assertThat(result.output().at("/candidate/candidates/0/value/id").isIntegralNumber()).isTrue();
    }
    @Test void blockingSchemaIssueIsErrorEvenWithCandidates() {
        var ordinary = outcome("{\"x\":2}");
        var blocked = new FileParseDebugOutcome(ordinary.completeness(), ordinary.candidates(),
                List.of(new FileParseDebugOutcome.Issue("root", "OUTPUT_SCHEMA_INVALID", "", "invalid", true)), List.of(), ordinary.counts());
        var result = new FileParseDebugEvaluation(new FileParseGoldenComparator(), json).evaluate(json.readTree("{\"x\":2}"),
                FileParseGoldenAssertions.exact(), blocked, ordinary);
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.ERROR);
        assertThat(result.errorCode()).isEqualTo("OUTPUT_SCHEMA_INVALID");
    }
    @Test void v2DiffDocumentsRecordKindsForEveryComparisonDirection() {
        var result = new FileParseDebugEvaluation(comparator(), json).evaluate(json.readTree("{\"v\":null}"),
                FileParseGoldenAssertions.exact(), outcome("{\"v\":{}}"), outcome("{\"v\":[]}"));
        assertThat(result.diff().path("schemaVersion").asString()).isEqualTo("file-parse-debug-diff/v2");
        assertKinds(result.diff().at("/candidateGolden/differences/0"), "NULL", "ARRAY");
        assertKinds(result.diff().at("/baselineGolden/differences/0"), "NULL", "OBJECT");
        assertKinds(result.diff().at("/baselineCandidate/differences/0"), "OBJECT", "ARRAY");
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(result.output().path("candidateValue")).isEqualTo(json.readTree("{\"v\":[]}"));
    }
    @Test void passAndErrorDiffDocumentsAlsoDeclareTheCurrentSchema() {
        var evaluation = new FileParseDebugEvaluation(comparator(), json);
        var pass = evaluation.evaluate(json.readTree("{}"), FileParseGoldenAssertions.exact(), null, outcome("{}"));
        assertThat(pass.status()).isEqualTo(FileParseGoldenComparator.Status.PASS);
        assertThat(pass.diff().path("schemaVersion").asString()).isEqualTo("file-parse-debug-diff/v2");
        assertThat(pass.diff().at("/candidateGolden/differences").isEmpty()).isTrue();
        var normal = outcome("{}");
        var blocked = new FileParseDebugOutcome(normal.completeness(), normal.candidates(),
                List.of(new FileParseDebugOutcome.Issue("root", "OUTPUT_SCHEMA_INVALID", "", "invalid", true)), List.of(), normal.counts());
        var error = evaluation.evaluate(json.readTree("{}"), FileParseGoldenAssertions.exact(), null, blocked);
        assertThat(error.status()).isEqualTo(FileParseGoldenComparator.Status.ERROR);
        assertThat(error.diff().path("schemaVersion").asString()).isEqualTo("file-parse-debug-diff/v2");
    }
    private static FileParseGoldenComparator comparator() { return new FileParseGoldenComparator(); }
    private static void assertKinds(tools.jackson.databind.JsonNode difference, String expected, String actual) {
        assertThat(difference.path("expectedKind").asString()).isEqualTo(expected);
        assertThat(difference.path("actualKind").asString()).isEqualTo(actual);
        assertThat(difference.path("expected").isNull()).isTrue();
        assertThat(difference.path("actual").isNull()).isTrue();
    }

}
