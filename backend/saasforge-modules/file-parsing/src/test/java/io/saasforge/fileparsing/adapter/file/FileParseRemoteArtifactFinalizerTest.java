package io.saasforge.fileparsing.adapter.file;

import io.saasforge.file.application.FinalizeInternalArtifactCommand;
import io.saasforge.file.application.InternalArtifactApplicationService;
import io.saasforge.file.application.InternalFileDescriptor;
import io.saasforge.fileparsing.core.stage.CompletedArtifactRef;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FileParseRemoteArtifactFinalizerTest {

    private static final Long TENANT_ID = 7L;
    private static final String CHECKSUM = "3".repeat(64);

    @Test
    void finalizesUploadedArtifactAndReturnsOnlySafeDescriptorFields() {
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.finalizeUpload(any(FinalizeInternalArtifactCommand.class)))
                .thenReturn(new InternalFileDescriptor(
                        "file-output-1",
                        "internal-file-output-1.json",
                        "application/json",
                        128L,
                        CHECKSUM
                ));
        FileParseRemoteArtifactFinalizer finalizer = new FileParseRemoteArtifactFinalizer(internalArtifacts);
        CompletedArtifactRef artifact = completedArtifact("file-output-1", 128L);

        List<FileParseRemoteArtifactFinalizer.FinalizedRemoteArtifact> finalized =
                finalizer.finalizeArtifacts(TENANT_ID,
                11L,
                List.of(artifact));

        assertThat(finalized).containsExactly(new FileParseRemoteArtifactFinalizer.FinalizedRemoteArtifact(
                "file-output-1",
                "EXTRACTED_JSON",
                "application/json",
                128L,
                CHECKSUM,
                "internal-file-output-1.json"
        ));
        verify(internalArtifacts).finalizeUpload(new FinalizeInternalArtifactCommand(
                TENANT_ID,
                11L,
                "file-output-1",
                "application/json",
                128L,
                CHECKSUM
        ));
        assertThat(finalized.toString().toLowerCase())
                .doesNotContain("url")
                .doesNotContain("header")
                .doesNotContain("token")
                .doesNotContain("authorization");
    }

    @Test
    void rejectsFinalizedDescriptorThatDoesNotMatchCallbackArtifact() {
        InternalArtifactApplicationService internalArtifacts = mock(InternalArtifactApplicationService.class);
        when(internalArtifacts.finalizeUpload(any(FinalizeInternalArtifactCommand.class)))
                .thenReturn(new InternalFileDescriptor(
                        "file-output-other",
                        "internal-file-output-other.json",
                        "application/json",
                        128L,
                        CHECKSUM
                ));
        FileParseRemoteArtifactFinalizer finalizer = new FileParseRemoteArtifactFinalizer(internalArtifacts);

        assertThatThrownBy(() -> finalizer.finalizeArtifacts(TENANT_ID,
                11L,
                List.of(completedArtifact("file-output-1", 128L))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("finalized artifact metadata conflicts");
    }

    private static CompletedArtifactRef completedArtifact(String fileCode, long sizeBytes) {
        return new CompletedArtifactRef(
                fileCode,
                "EXTRACTED_JSON",
                "application/json",
                sizeBytes,
                CHECKSUM
        );
    }
}
