package io.saasforge.fileparsing.core.profile;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.fileparsing.core.stage.FileParseOutputValidationException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseSchemaPagePartitionTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void bindsActualPageRangeAsProviderInstructionWithoutLeakingSaaSForgeAnnotation() throws Exception {
        var bound = FileParseSchemaPagePartition.bind(schema(), 3);
        var pages = bound.path("properties").path("pageGroups").path("items")
                .path("properties").path("pages");

        assertThat(bound.path("properties").path("pageGroups")
                .has(FileParseSchemaPagePartition.PAGE_PARTITION_FIELD)).isFalse();
        assertThat(pages.path("description").asText())
                .contains("each physical page exactly once")
                .contains("1 through 3");
    }

    @Test
    void acceptsAnExactPhysicalPagePartition() throws Exception {
        FileParseSchemaPagePartition.validate(
                mapper.readTree("{\"pageGroups\":[{\"pages\":[2,1]},{\"pages\":[3]}]}"),
                schema(),
                3
        );
    }

    @Test
    void rejectsInventedDuplicatedAndMissingPhysicalPages() throws Exception {
        for (String output : java.util.List.of(
                "{\"pageGroups\":[{\"pages\":[1,2]}]}",
                "{\"pageGroups\":[{\"pages\":[1]},{\"pages\":[1]}]}",
                "{\"pageGroups\":[{\"pages\":[1]}]}"
        )) {
            assertThatThrownBy(() -> FileParseSchemaPagePartition.validate(
                    mapper.readTree(output), schema(), output.contains("2") ? 1 : 2))
                    .isInstanceOf(FileParseOutputValidationException.class)
                    .hasMessage("FILE_PARSE_AI_OUTPUT_INVALID_PAGE_PARTITION");
        }
    }

    @Test
    void removesAnInvalidOptionalPartitionWithoutChangingOtherAiFacts() throws Exception {
        var sanitized = FileParseSchemaPagePartition.sanitize(
                mapper.readTree("{\"documentType\":\"receipt\",\"pageGroups\":[{\"pages\":[1,2]}]}"),
                schema(),
                1
        );

        assertThat(sanitized.changed()).isTrue();
        assertThat(sanitized.output()).isEqualTo(mapper.readTree("{\"documentType\":\"receipt\"}"));
    }

    @Test
    void rejectsInvalidPartitionSchemaAtPublicationBoundary() throws Exception {
        var invalid = mapper.readTree("""
                {"type":"object","properties":{"pageGroups":{
                  "type":"array","x-file-parse-page-partition-field":"pages",
                  "items":{"type":"object","properties":{"pages":{"type":"string"}}}
                }}}
                """);

        assertThatThrownBy(() -> FileParseSchemaPagePartition.bind(invalid, 1))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("pages");
    }

    private tools.jackson.databind.JsonNode schema() throws Exception {
        return mapper.readTree("""
                {"type":"object","properties":{"pageGroups":{
                  "type":"array","x-file-parse-page-partition-field":"pages",
                  "items":{"type":"object","properties":{"pages":{
                    "type":"array","items":{"type":"integer","minimum":1}
                  }}}
                }}}
                """);
    }
}
