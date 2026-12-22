package io.saasforge.fileparsing.core.business;

import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseSummaryProjectionTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void emptyDeclarationDoesNotExposeCandidateFields() throws Exception {
        assertThat(FileParseSummaryProjection.empty().project(mapper.readTree(
                "{\"bankName\":\"private\",\"accountNo\":\"123\"}"))).isEmpty();
    }

    @Test
    void projectsDeclaredFieldsInSourcePriorityOrderWithoutExposingOtherData() throws Exception {
        var projection = new FileParseSummaryProjection(
                List.of("label", "referenceId", "count", "flags"),
                List.of("", "/details/0"), List.of());
        var summary = projection.project(mapper.readTree("""
                {"label":" root ","secret":"hidden","details":[{
                  "label":"nested", "referenceId":9007199254740993,"count":2,
                  "flags":["ok",null,{"secret":"hidden"},false]}]}
                """));
        assertThat(summary).hasSize(4).containsEntry("label", "root")
                .containsEntry("referenceId", "9007199254740993")
                .containsEntry("count", 2L).containsEntry("flags", List.of("ok", false));
    }

    @Test
    void missingSourcesAndNonScalarValuesDoNotProduceSummaryValues() throws Exception {
        var projection = new FileParseSummaryProjection(List.of("label"), List.of("/missing", ""), List.of());
        assertThat(projection.project(mapper.readTree("{\"label\":{\"secret\":true}}"))).isEmpty();
    }

    @Test
    void rejectsInvalidPathsAndDuplicateColumns() {
        assertThatThrownBy(() -> new FileParseSummaryProjection(List.of("label"), List.of("invalid"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        var column = new FileParseSummaryColumn("label", "Label", 120);
        assertThatThrownBy(() -> new FileParseSummaryProjection(List.of("label"), List.of(""), List.of(column, column)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void businessSummaryCannotUseSaaSForgeOrSensitiveKeys() {
        assertThatThrownBy(() -> new FileParseSummaryProjection(List.of("status"), List.of(""), List.of()))
                .hasMessageContaining("saasforge key");
        assertThatThrownBy(() -> new FileParseSummaryProjection(List.of("accountNo"), List.of(""), List.of()))
                .hasMessageContaining("sensitive field");
    }

    @Test
    void validatesScalarShapeBeforePublishingBusinessNamespace() {
        assertThat(FileParseSafeSummaryContributor.validate(mapper, Map.of(
                "bankName", " HSBC ", "flags", List.of("matched", true), "accountTail", "4838"
        ))).containsEntry("bankName", "HSBC");
        assertThatThrownBy(() -> FileParseSafeSummaryContributor.validate(
                mapper, Map.of("nested", Map.of("secret", "value"))))
                .hasMessageContaining("JSON scalars");
    }

    @Test
    void acceptsSummaryStringsLongerThan512CharactersWithinFieldByteLimit() {
        String summary = "票".repeat(1024);

        assertThat(FileParseSafeSummaryContributor.validate(mapper, Map.of("summary", summary)))
                .containsEntry("summary", summary);
    }

    @Test
    void rejectsSummaryFieldsThatExceedFourKiB() {
        assertThatThrownBy(() -> FileParseSafeSummaryContributor.validate(
                mapper, Map.of("summary", "x".repeat(4095))))
                .hasMessageContaining("4 KiB");
    }
}
