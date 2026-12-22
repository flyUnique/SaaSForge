package io.saasforge.app.credential.storage;

import io.saasforge.common.crypto.Sha256Digests;
import io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.SetBucketVersioningArgs;
import io.minio.StatObjectArgs;
import io.minio.errors.ErrorResponseException;
import io.minio.messages.VersioningConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.util.Arrays;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ManagedMinioPinnedDeletionTest {
    @Test
    void deletesOnlyTheAdoptedVersionAndKeepsTheCurrentVersionVisible() throws Exception {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.initialize();
        var clock = Clock.systemUTC();
        try (var minio = new OwnedMinioFixture();
                var sdk = MinioClient.builder().endpoint(minio.endpoint()).region("us-east-1")
                        .credentials(minio.access(), minio.secret()).build()) {
            sdk.disableVirtualStyleEndpoint();
            sdk.setBucketVersioning(SetBucketVersioningArgs.builder().bucket(minio.bucket())
                    .config(new VersioningConfiguration(VersioningConfiguration.Status.ENABLED, null, null, null)).build());
            var key = "adopted/preprocess-result.json";
            var original = "original".getBytes(UTF_8);
            var originalVersion = put(sdk, minio.bucket(), key, original);
            var nextVersion = put(sdk, minio.bucket(), key, "replacement".getBytes(UTF_8));
            assertThat(originalVersion).isNotBlank().isNotEqualTo(nextVersion);
            assertThat(nextVersion).isNotBlank();

            var target = new StorageWriteObligation.Target(71L, "MINIO", minio.bucket(), minio.endpoint(),
                    "us-east-1", "us-east-1");
            var context = SecurityContext.systemExecution(new TenantContext(31L, "test", "TEST", "Test", 1),
                    new AppContext(41L, "test", "Test", 1), "test", "retention-job:61");
            var execution = StorageWriteObligation.Execution.from(context);
            var identity = new StorageWriteObligation.Identity(11L, 31L, 41L, 51L, 52L, target.revisionId(), key,
                    "FILE_TEST", "TEST_RESULT", "81", "OUTPUT", "application/json", (long) original.length,
                    Sha256Digests.bytes(original), StorageWriteObligation.Mode.DIRECT, null, "owned-test-write");
            var operation = StorageOperationFixture.versionedDelete(execution, identity, target, 61L, originalVersion);
            var mutableVersion = StorageOperationFixture.versionedDelete(execution, identity, target, 61L, "null");
            try (var storage = new ManagedMinioObjectStorage(target,
                    (actual, requested, registered) -> fixtureLease(minio, clock), clock, scheduler)) {
                var actual = new StorageCredentialExecution.InheritedRetention(context);
                assertThatThrownBy(() -> storage.deleteObject(actual, mutableVersion, key))
                        .isInstanceOf(FileStorageException.class).hasMessage("managed MinIO operation denied");
                storage.deleteObject(actual, operation, key);
            }

            assertThatThrownBy(() -> sdk.statObject(StatObjectArgs.builder().bucket(minio.bucket()).object(key)
                    .versionId(originalVersion).build())).isInstanceOfSatisfying(ErrorResponseException.class,
                    missing -> assertThat(missing.errorResponse().code()).isIn("NoSuchKey", "NoSuchVersion"));
            assertThat(sdk.statObject(StatObjectArgs.builder().bucket(minio.bucket()).object(key).build()).versionId())
                    .isEqualTo(nextVersion);
        } finally {
            scheduler.shutdown();
        }
    }

    private static String put(MinioClient client, String bucket, String key, byte[] content) throws Exception {
        return client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                .stream(new ByteArrayInputStream(content), (long) content.length, -1L).build()).versionId();
    }

    private static StorageManagedCredentialPort.Lease fixtureLease(OwnedMinioFixture minio, Clock clock) {
        return new StorageManagedCredentialPort.Lease() {
            @Override public StorageManagedCredentialPort.Generation generation() {
                return new StorageManagedCredentialPort.Generation(1L, 1L, 1L, 1L);
            }

            @Override public <T> T withAws(StorageManagedCredentialPort.AwsUse<T> use) {
                var secret = minio.secret().toCharArray();
                var expiresAt = clock.instant().plusSeconds(30);
                try {
                    return use.use(minio.access(), secret, null, new StorageManagedCredentialPort.Validity(expiresAt, expiresAt));
                } finally {
                    Arrays.fill(secret, '\0');
                }
            }

            @Override public <T> T withTencent(StorageManagedCredentialPort.TencentUse<T> use) {
                throw new AssertionError("MinIO must use the AWS credential lease");
            }
        };
    }
}
