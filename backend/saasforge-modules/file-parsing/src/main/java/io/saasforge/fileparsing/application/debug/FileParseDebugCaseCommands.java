package io.saasforge.fileparsing.application.debug;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Mode;
import io.saasforge.fileparsing.core.debug.FileParseDebugSourceSelection;
import io.saasforge.fileparsing.core.debug.FileParseGoldenAssertions;
import tools.jackson.databind.JsonNode;
import java.util.List;
import java.util.Objects;

/** HTTP-ready inputs: identity, authority, hashes and frozen source facts are server-owned. */
public final class FileParseDebugCaseCommands {
    private FileParseDebugCaseCommands() { }
    public record Create(String code, String description, List<String> tags) {
        public Create { tags = List.copyOf(tags); }
    }
    public record Update(long expectedVersion, String code, String description, List<String> tags) {
        public Update { if (expectedVersion < 0) throw new IllegalArgumentException("negative version"); tags = List.copyOf(tags); }
    }
    /** Capture mode validates available source evidence; it does not choose a future evaluation's mode or rules. */
    public record Append(long expectedVersion, FileParseDebugSourceSelection selection, Mode captureMode,
            JsonNode expected, FileParseGoldenAssertions assertions) {
        public Append {
            if (expectedVersion < 0) throw new IllegalArgumentException("negative version");
            Objects.requireNonNull(selection); Objects.requireNonNull(captureMode); Objects.requireNonNull(expected); Objects.requireNonNull(assertions);
            expected = expected.deepCopy();
        }
        @Override public JsonNode expected() { return expected.deepCopy(); }
    }
}
