package io.saasforge.file.application;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class FilePropertiesTest {

    @Test
    void defaultsStorageProviderToMinio() {
        FileProperties properties = new FileProperties();

        assertThat(properties.getStorage().getProvider()).isEqualTo("minio");
        assertThat(properties.getStorage().getAccessKey()).isEqualTo("CHANGE_ME_STORAGE_ACCESS_KEY");
        assertThat(properties.getStorage().getSecretKey()).isEqualTo("CHANGE_ME_STORAGE_SECRET_KEY");
        assertThat(properties.getPresignedUploadTtl()).hasMinutes(15);
        assertThat(properties.getPresignedAccessTtl()).hasMinutes(5);
        assertThat(properties.getMaxSizeBytes()).isEqualTo(25L * 1024 * 1024);
    }
}
