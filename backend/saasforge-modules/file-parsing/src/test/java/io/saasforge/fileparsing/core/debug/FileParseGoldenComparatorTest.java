package io.saasforge.fileparsing.core.debug;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseGoldenComparatorTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final FileParseGoldenComparator comparator = new FileParseGoldenComparator();

    @Test void decimalIsExactUnlessToleranceExplicitAndArrayOrderIsPreserved() {
        var expected = json.readTree("{\"amount\":1.10,\"rows\":[1,2]}");
        assertThat(comparator.compare(expected, json.readTree("{\"amount\":1.11,\"rows\":[2,1]}"),
                FileParseGoldenAssertions.exact(), null).differences()).hasSize(3);
        var assertions = new FileParseGoldenAssertions(List.of("/rows"), Map.of("/amount", new BigDecimal("0.01")),
                Map.of(), List.of(), List.of(), List.of(), null, 100);
        assertThat(comparator.compare(expected, json.readTree("{\"amount\":1.11,\"rows\":[2,1]}"), assertions, null).status())
                .isEqualTo(FileParseGoldenComparator.Status.PASS);
    }

    @Test void explicitUniqueArrayKeyPairsRowsAndRejectsDuplicatesOnEitherSide() {
        var assertions = new FileParseGoldenAssertions(List.of(), Map.of(), Map.of("/rows", "/id"),
                List.of(), List.of(), List.of(), null, 100);
        var expected = json.readTree("{\"rows\":[{\"id\":\"a\",\"v\":1},{\"id\":\"b\",\"v\":2}]}");
        assertThat(comparator.compare(expected, json.readTree("{\"rows\":[{\"id\":\"b\",\"v\":2},{\"id\":\"a\",\"v\":1}]}"), assertions, null).status())
                .isEqualTo(FileParseGoldenComparator.Status.PASS);
        assertThatThrownBy(() -> comparator.validateExpected(json.readTree("{\"rows\":[{\"id\":\"a\"},{\"id\":\"a\"}]}"), assertions))
                .isInstanceOf(IllegalArgumentException.class);
        var result = comparator.compare(expected, json.readTree("{\"rows\":[{\"id\":\"a\"},{\"id\":\"a\"}]}"), assertions, null);
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.ERROR);
        assertThat(result.errorCode()).isEqualTo("DEBUG_DUPLICATE_ARRAY_KEY");
        assertThat(result.differences()).isEmpty();
    }

    @Test void missingActualArrayIsAnOrdinaryDifference() { pairedMismatch("{}","VALUE"); }
    @Test void nullActualArrayIsAnOrdinaryDifference() { pairedMismatch("{\"rows\":null}","VALUE"); }
    @Test void wrongActualArrayTypeIsAnOrdinaryDifference() { pairedMismatch("{\"rows\":42}","VALUE"); }
    @Test void missingActualMemberKeyHasItsOwnDifference() { pairedMismatch("{\"rows\":[{\"v\":1}]}","ARRAY_KEY_INVALID"); }
    private void pairedMismatch(String actual,String reason) {
        var assertions=new FileParseGoldenAssertions(List.of(),Map.of(),Map.of("/rows","/id"),List.of(),List.of(),List.of(),null,100);
        var expected=json.readTree("{\"rows\":[{\"id\":\"a\",\"v\":1}]}");
        var result=comparator.compare(expected,json.readTree(actual),assertions,null);
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(result.errorCode()).isNull();
        assertThat(result.differences()).extracting(FileParseGoldenComparator.Difference::reason).containsExactly(reason);
        assertThatThrownBy(() -> comparator.validateExpected(json.readTree(actual),assertions)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void truncationAndProviderErrorsRemainSeparateFromOrdinaryDifferences() {
        var assertions = new FileParseGoldenAssertions(List.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(), null, 1);
        var result = comparator.compare(json.readTree("[1,2,3]"), json.readTree("[4,5,6]"), assertions, null);
        assertThat(result.differences()).hasSize(1);
        assertThat(result.truncated()).isTrue();
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        var error = comparator.compare(json.readTree("{}"), null, assertions, "OCR_TIMEOUT");
        assertThat(error.status()).isEqualTo(FileParseGoldenComparator.Status.ERROR);
        assertThat(error.differences()).isEmpty();
        assertThat(error.errorCode()).isEqualTo("OCR_TIMEOUT");
    }

    @Test void expectedFailureAndRequiredAbsentCanonicalDateAreExplicit() {
        var expectedFailure = new FileParseGoldenAssertions(List.of(), Map.of(), Map.of(), List.of(), List.of(), List.of(), "OCR_INVALID_CONTENT", 100);
        assertThat(comparator.compare(json.readTree("{}"), null, expectedFailure, "OCR_INVALID_CONTENT").status())
                .isEqualTo(FileParseGoldenComparator.Status.PASS);
        var assertions = new FileParseGoldenAssertions(List.of(), Map.of(), Map.of(), List.of("/name"), List.of("/secret"), List.of("/date"), null, 100);
        assertThat(comparator.compare(json.readTree("{\"name\":\"a\",\"date\":\"2026-10-27\"}"),
                json.readTree("{\"date\":\"2026-10-27T00:00:00Z\",\"secret\":1}"), assertions, null).status())
                .isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThatThrownBy(() -> comparator.validateExpected(json.readTree("{\"date\":\"yesterday\"}"), assertions))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void explicitPageAndCandidateCountsRemainIndependentOfIgnoredJsonPaths() {
        var assertions = FileParseGoldenAssertions.exact().withCounts(2, 3);
        var expected = json.readTree("{}");
        assertThat(comparator.compare(expected, expected, assertions, null,
                new FileParseGoldenComparator.Counts(2, 3)).status()).isEqualTo(FileParseGoldenComparator.Status.PASS);
        var mismatch = comparator.compare(expected, expected, assertions, null,
                new FileParseGoldenComparator.Counts(1, 4));
        assertThat(mismatch.differences()).extracting(FileParseGoldenComparator.Difference::reason)
                .containsExactly("PAGE_COUNT", "CANDIDATE_COUNT");
        assertThatThrownBy(() -> comparator.compare(expected, expected, assertions, null))
                .hasMessageContaining("count facts");
        assertThatThrownBy(() -> FileParseGoldenAssertions.exact().withCounts(-1, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("kindCases")
    void differenceKindsDescribeOriginalValuesBeforeSnapshotElision(String expected, String actual,
            String expectedKind, String actualKind, String expectedSummary, String actualSummary) {
        var strict = io.saasforge.common.json.JsonContractSupport.strictMapper();
        var left = strict.readTree(expected); var right = strict.readTree(actual);
        var result = comparator.compare(left, right, FileParseGoldenAssertions.exact(), null);
        assertThat(result.status()).isEqualTo(FileParseGoldenComparator.Status.FAIL);
        assertThat(result.differences()).hasSize(1);
        var difference = strict.valueToTree(result).at("/differences/0");
        assertThat(difference.path("path").asString()).isEqualTo("/v");
        assertThat(difference.path("expectedKind").asString()).isEqualTo(expectedKind);
        assertThat(difference.path("actualKind").asString()).isEqualTo(actualKind);
        assertThat(difference.path("expected")).isEqualTo(strict.readTree(expectedSummary));
        assertThat(difference.path("actual")).isEqualTo(strict.readTree(actualSummary));
        assertThat(left).isEqualTo(strict.readTree(expected));
        assertThat(right).isEqualTo(strict.readTree(actual));
    }
    private static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> kindCases() {
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of("{}", "{\"v\":null}", "MISSING", "NULL", "null", "null"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":null}", "{}", "NULL", "MISSING", "null", "null"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":{}}", "{\"v\":[]}", "OBJECT", "ARRAY", "null", "null"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":[]}", "{\"v\":{}}", "ARRAY", "OBJECT", "null", "null"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":\"old\"}", "{\"v\":7}", "STRING", "NUMBER", "\"old\"", "7"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":true}", "{\"v\":false}", "BOOLEAN", "BOOLEAN", "true", "false"),
                org.junit.jupiter.params.provider.Arguments.of("{\"v\":9007199254740993.01}", "{\"v\":9007199254740993.02}", "NUMBER", "NUMBER", "9007199254740993.01", "9007199254740993.02"));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {4094, 4095})
    void scalarSnapshotLimitKeepsItsKindWithoutRepeatingLongContent(int length) {
        var result = comparator.compare(json.createObjectNode().put("v", "x".repeat(length)),
                json.createObjectNode().put("v", "changed"), FileParseGoldenAssertions.exact(), null);
        var difference = json.valueToTree(result).at("/differences/0");
        assertThat(difference.path("expectedKind").asString()).isEqualTo("STRING");
        assertThat(difference.path("actualKind").asString()).isEqualTo("STRING");
        if (length == 4094) assertThat(difference.path("expected").asString()).hasSize(4094);
        else assertThat(difference.path("expected").isNull()).isTrue();
        assertThat(difference.path("actual").asString()).isEqualTo("changed");
    }
    @Test void missingKeyedArrayMemberKeepsTheUnwrappedObjectKind() {
        var assertions = new FileParseGoldenAssertions(List.of(), Map.of(), Map.of("/rows", "/id"), List.of(), List.of(), List.of(), null, 100);
        var result = comparator.compare(json.readTree("{\"rows\":[{\"id\":\"a\"}]}"), json.readTree("{\"rows\":[]}"), assertions, null);
        var difference = json.valueToTree(result).at("/differences/0");
        assertThat(difference.path("reason").asString()).isEqualTo("ARRAY_KEY_MISSING");
        assertThat(difference.path("expectedKind").asString()).isEqualTo("OBJECT");
        assertThat(difference.path("actualKind").asString()).isEqualTo("MISSING");
        assertThat(difference.path("expected").isNull()).isTrue();
        assertThat(difference.path("actual").isNull()).isTrue();
    }

}
