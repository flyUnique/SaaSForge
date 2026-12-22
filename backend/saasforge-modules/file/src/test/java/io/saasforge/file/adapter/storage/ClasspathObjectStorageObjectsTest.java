package io.saasforge.file.adapter.storage;

import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.StorageWriteRepository;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

class ClasspathObjectStorageObjectsTest {

    @Test
    void readsClasspathPngObject() throws Exception {
        String objectKey = "classpath:/static/brand/test-logo.png";

        GetObjectResponse object = ClasspathObjectStorageObjects.getObject(objectKey);
        ObjectMetadata metadata = ClasspathObjectStorageObjects.getObjectMetadata(objectKey);

        byte[] expected = "test-logo-content\n".getBytes(StandardCharsets.UTF_8);
        assertThat(object.objectKey()).isEqualTo(objectKey);
        assertThat(object.contentType()).isEqualTo("image/png");
        assertThat(object.sizeBytes()).isEqualTo((long) expected.length);
        assertThat(object.checksumSha256()).isEqualTo(sha256(expected));
        assertThat(object.content()).isEqualTo(expected);
        assertThat(metadata.contentType()).isEqualTo("image/png");
        assertThat(metadata.sizeBytes()).isEqualTo((long) expected.length);
        assertThat(metadata.checksumSha256()).isEqualTo(sha256(expected));
    }

    @Test
    void managedPortKeepsLocalReadsAndRejectsBareRemoteKeys() {
        var targets = mock(StorageWriteRepository.class);
        try (var storage = new ManagedObjectStoragePort(targets, (execution, operation, target) -> {
            throw new AssertionError("Local reads must not open material");
        }, operation -> {
            throw new AssertionError("Local reads must not resolve an execution");
        }, Clock.systemUTC(), new ThreadPoolTaskScheduler())) {
            String local = "classpath:/static/brand/test-logo.png";
            assertThat(storage.getObject(local).content()).isEqualTo("test-logo-content\n".getBytes(StandardCharsets.UTF_8));
            assertThat(storage.getObjectMetadata(local).contentType()).isEqualTo("image/png");
            assertThatThrownBy(() -> storage.getObject("remote/object")).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> storage.getObjectMetadata("remote/object")).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> storage.getObjectBounded("remote/object", 4)).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> storage.openObjectBounded("remote/object", 4)).isInstanceOf(FileAccessDeniedException.class);
            assertThatThrownBy(() -> storage.deleteObject("remote/object")).isInstanceOf(FileAccessDeniedException.class);
            verifyNoInteractions(targets);
        }
    }

    private static String sha256(byte[] content) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(content));
    }
}
