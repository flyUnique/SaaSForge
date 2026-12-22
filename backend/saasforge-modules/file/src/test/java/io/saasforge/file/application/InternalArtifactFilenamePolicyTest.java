package io.saasforge.file.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InternalArtifactFilenamePolicyTest {

    private final InternalArtifactFilenamePolicy policy = new InternalArtifactFilenamePolicy();

    @Test
    void controlledCsvArtifactsHaveGeneratedNamesAndAnExplicitNativeExtension() {
        assertThat(policy.canonicalMimeType("text/csv; charset=UTF-8")).isEqualTo("text/csv");
        assertThat(policy.filename("native-1", "text/csv")).isEqualTo("internal-native-1.csv");
        var asset = io.saasforge.file.domain.FileAsset.availableInternalDirect(1L, 7L, "native-1", "text/csv", 3L,
                "a".repeat(64), "local", "test", "internal/native-1", "idem-1", java.time.Instant.parse("2026-10-23T00:00:00Z"));
        assertThat(asset.extension()).isEqualTo("csv");
    }

    @Test
    void derivesOnlyGeneratedFilenameFromCanonicalMimeType() {
        assertThat(policy.filename("file_01", "image/jpeg")).isEqualTo("internal-file_01.jpg");
        assertThat(policy.filename("file_01", "image/png")).isEqualTo("internal-file_01.png");
        assertThat(policy.filename("file_01", "image/webp")).isEqualTo("internal-file_01.webp");
        assertThat(policy.filename("file_01", "application/pdf")).isEqualTo("internal-file_01.pdf");
        assertThat(policy.filename("file_01", "application/zip")).isEqualTo("internal-file_01.zip");
        assertThat(policy.filename("file_01", "application/octet-stream")).isEqualTo("internal-file_01.bin");
        assertThat(policy.filename("file_01", "application/json")).isEqualTo("internal-file_01.json");
        assertThat(policy.filename("file_01", "text/plain")).isEqualTo("internal-file_01.txt");
    }

    @Test
    void normalizesSupportedParameterizedMimeBeforeFilenameDerivation() {
        assertThat(policy.canonicalMimeType("Application/PDF; charset=UTF-8")).isEqualTo("application/pdf");
        assertThat(policy.filename("file_01", "application/pdf; charset=utf-8"))
                .isEqualTo("internal-file_01.pdf");
        assertThat(policy.canonicalMimeType("application/x-zip-compressed")).isEqualTo("application/zip");
        assertThat(policy.filename("file_01", "application/x-zip-compressed"))
                .isEqualTo("internal-file_01.zip");
    }

    @Test
    void rejectsUnknownMimeTypesAndDoesNotAcceptCallerFilenames() {
        assertThatThrownBy(() -> policy.filename("file_01", "application/vnd.unknown"))
                .isInstanceOf(FileValidationException.class);
        assertThatThrownBy(() -> policy.canonicalMimeType("../../caller-name.pdf"))
                .isInstanceOf(FileValidationException.class);
    }
}
