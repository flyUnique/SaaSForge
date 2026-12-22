package io.saasforge.file.adapter.persistence.mybatis;

import io.saasforge.file.domain.FileActorType;
import io.saasforge.file.domain.FileAsset;
import io.saasforge.file.domain.FileAssetStatus;
import io.saasforge.file.domain.FileBinding;
import io.saasforge.file.domain.FileSensitivityLevel;
import io.saasforge.file.domain.FileUploadMode;
import io.saasforge.file.domain.FileVisibility;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class FileEntityConverterTest {

    private final FileEntityConverter converter = new FileEntityConverter();

    @Test
    void convertsFileAssetToEntityAndBack() {
        FileAsset asset = new FileAsset(
                1001L,
                1L,
                "file_abc",
                "passport.pdf",
                "application/pdf",
                "pdf",
                2048L,
                "sha256",
                "minio",
                "saasforge",
                "platform-default/file_abc.pdf",
                "v1",
                FileUploadMode.PRESIGNED,
                Instant.parse("2026-07-08T00:15:00Z"), null,
                "idem-1",
                FileAssetStatus.PENDING_UPLOAD,
                FileSensitivityLevel.RESTRICTED,
                FileActorType.SYS_USER,
                2001L,
                Instant.parse("2026-07-08T00:00:00Z"),
                Instant.parse("2026-07-08T00:01:00Z"),
                null,
                3L
        );

        FileAssetEntity entity = converter.toAssetEntity(asset);

        assertThat(entity.getId()).isEqualTo(1001L);
        assertThat(entity.getFileCode()).isEqualTo("file_abc");
        assertThat(entity.getUploadMode()).isEqualTo("PRESIGNED");
        assertThat(entity.getStatus()).isEqualTo("PENDING_UPLOAD");
        assertThat(entity.getSensitivityLevel()).isEqualTo("RESTRICTED");
        assertThat(entity.getCreatedByType()).isEqualTo("SYS_USER");

        assertThat(converter.toAssetDomain(entity)).isEqualTo(asset);
    }

    @Test
    void convertsFileBindingToEntityAndBack() {
        FileBinding binding = new FileBinding(3001L, 1L, 1L, 1001L, "document_case", "kyc_001", "identity_document", FileVisibility.COMPLIANCE, 10, FileActorType.SYS_USER, 2001L, Instant.parse("2026-07-08T00:00:00Z"), null, null, null, null, null);

        FileBindingEntity entity = converter.toBindingEntity(binding);

        assertThat(entity.getId()).isEqualTo(3001L);
        assertThat(entity.getFileId()).isEqualTo(1001L);
        assertThat(entity.getBizType()).isEqualTo("document_case");
        assertThat(entity.getVisibility()).isEqualTo("COMPLIANCE");
        assertThat(entity.getBoundByType()).isEqualTo("SYS_USER");

        assertThat(converter.toBindingDomain(entity)).isEqualTo(binding);
    }
}
