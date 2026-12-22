package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Fixed author expectations, never captured or inferred from an actual run. */
public record FileParseDebugDemoReferenceView(String profileCode, int profileVersionNo, String sampleFilename,
        String sampleContentType, int sampleSizeBytes, String sampleChecksumSha256, String description,
        List<String> instructions, JsonNode expected, FileParseGoldenAssertions assertions) {
    public FileParseDebugDemoReferenceView {
        instructions = List.copyOf(instructions);
        expected = expected.deepCopy();
    }
    @Override public JsonNode expected() { return expected.deepCopy(); }
}
