package io.saasforge.fileparsing.core.stage;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FileParseStageCompletionArtifactsTest {

    private static final String CHECKSUM = "1".repeat(64);

    @Test
    void matchesReservedFileWithoutAnIndependentAuthorizationIdentifier() {
        assertThatCode(() -> FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                preparedOutputRefs(),
                List.of(new CompletedArtifactRef("file-output-1", "PREPROCESS_PAGE", "image/png", 1024L, CHECKSUM))
        )).doesNotThrowAnyException();
    }

    @Test
    void rejectsFileRoleMimeAndBudgetChangesAfterPreparation() {
        for (CompletedArtifactRef changed : List.of(
                new CompletedArtifactRef("another-file", "PREPROCESS_PAGE", "image/png", 128L, CHECKSUM),
                new CompletedArtifactRef("file-output-1", "OCR_RAW", "image/png", 128L, CHECKSUM),
                new CompletedArtifactRef("file-output-1", "PREPROCESS_PAGE", "image/jpeg", 128L, CHECKSUM),
                new CompletedArtifactRef("file-output-1", "PREPROCESS_PAGE", "image/png", 1025L, CHECKSUM)
        )) {
            assertThatThrownBy(() -> FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                    preparedOutputRefs(), List.of(changed)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not match prepared output upload");
        }
    }

    @Test
    void stillRequiresEveryRequiredOutputSlot() {
        var required = new java.util.LinkedHashMap<>(preparedOutputUpload());
        required.put("required", true);
        assertThatThrownBy(() -> FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                Map.of("preprocess-page-1", required), List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("do not match prepared output uploads");
    }

    @Test
    void rejectsDuplicateCompletedFileCodes() {
        CompletedArtifactRef artifact = new CompletedArtifactRef(
                "file-output-1",
                "PREPROCESS_PAGE",
                "image/png",
                128L,
                CHECKSUM
        );

        assertThatThrownBy(() -> FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                preparedOutputRefs(),
                List.of(artifact, artifact),
                false
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate completed artifact fileCode");
    }

    @Test
    void rejectsDuplicatePreparedFileCodes() {
        Map<String, Object> refs = Map.of(
                "slot-1", preparedOutputUpload(),
                "slot-2", preparedOutputUpload()
        );

        assertThatThrownBy(() -> FileParseStageCompletionArtifacts.requirePreparedOutputUploadsMatch(
                refs,
                List.of(),
                false
        ))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate prepared output fileCode");
    }

    private static Map<String, Object> preparedOutputRefs() {
        return Map.of("upload-1", preparedOutputUpload());
    }

    private static Map<String, Object> preparedOutputUpload() {
        return Map.ofEntries(
                Map.entry("fileCode", "file-output-1"),
                Map.entry("artifactRole", "PREPROCESS_PAGE"),
                Map.entry("allowedContentTypes", List.of("image/png")),
                Map.entry("maximumBytes", 1024L),
                Map.entry("required", false),
                Map.entry("slotCode", "preprocess-page-1")
        );
    }
}
