package io.saasforge.app.credential.storage;

import io.saasforge.file.adapter.storage.minio.ManagedMinioObjectStorage;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.application.StorageOperationFixture;
import io.saasforge.file.domain.StorageWriteObligation;
import io.saasforge.file.domain.StorageWriteObligation.Target;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.StorageManagedCredentialPort;
import io.saasforge.security.AppContext;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

import java.io.ByteArrayInputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Real test-owned MinIO, isolated data and synthetic root. Authority is tested in the separate real App PG suite. */
class ManagedMinioOwnedServerTest {
    @Test void ownedMinioAcceptsManagedNativeReadWriteStatSignDeleteAndExactRawKeys() throws Exception {
        try (var server = new OwnedMinioFixture()) {
            var target = new Target(1L, "MINIO", server.bucket(), server.endpoint(), "us-east-1", "us-east-1");
            var scheduler = new ThreadPoolTaskScheduler();
            scheduler.setRemoveOnCancelPolicy(true); scheduler.initialize();
            try (var storage = new ManagedMinioObjectStorage(target, material(server.access(), server.secret()), Clock.systemUTC(), scheduler);
                    var http = HttpClient.newHttpClient()) {
                var context = SecurityContext.systemExecution(new TenantContext(11L, "fixture", "TEST", "Fixture", 1),
                        new AppContext(22L, "fixture", "Fixture", 1), "test", "owned-native-server-fixture");
                var execution = new StorageCredentialExecution.Session(context); // Explicit transport-only authority fixture.
                String key = "original/space +%中文.txt";
                String checksum = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";
                var identity = identity(key, checksum, StorageWriteObligation.Mode.DIRECT, null);
                storage.putObject(execution, operation(FileStorageOperation.Action.WRITE, identity, target, context),
                        new PutObjectRequest("FILE", key, "text/plain", 3L, checksum, new ByteArrayInputStream("abc".getBytes())));
                var metadata = storage.getObjectMetadata(execution, operation(FileStorageOperation.Action.STAT, identity, target, context), key);
                assertThat(metadata.sizeBytes()).isEqualTo(3L); assertThat(metadata.checksumSha256()).isEqualTo(checksum);
                assertThat(storage.getObject(execution, operation(FileStorageOperation.Action.READ, identity, target, context), key).content()).isEqualTo("abc".getBytes());
                assertThat(storage.getObjectBounded(execution, operation(FileStorageOperation.Action.READ, identity, target, context), key, 3).content()).isEqualTo("abc".getBytes());
                assertThatThrownBy(() -> storage.getObjectBounded(execution, operation(FileStorageOperation.Action.READ, identity, target, context), key, 2))
                        .isInstanceOf(io.saasforge.file.application.FileStorageException.class);
                try (var stream = storage.openObjectBounded(execution, operation(FileStorageOperation.Action.READ, identity, target, context), key, 3)) {
                    assertThat(stream.readAllBytes()).isEqualTo("abc".getBytes());
                }
                var signed = storage.createPresignedAccess(execution, operation(FileStorageOperation.Action.SIGN_ACCESS, identity, target, context),
                        new PresignedAccessRequest("FILE", key, "file.txt", "text/plain", FileAccessAction.DOWNLOAD, Instant.now().plusSeconds(180)));
                assertThat(signed.expiresAt()).isAfter(Instant.now().plusSeconds(120));
                var downloaded = http.send(HttpRequest.newBuilder(signed.url()).timeout(Duration.ofSeconds(5)).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                assertThat(downloaded.statusCode()).isEqualTo(200); assertThat(downloaded.body()).isEqualTo("abc".getBytes());
                String directKey = "original/direct +%中文.txt";
                Instant expiry = Instant.now().plusSeconds(180);
                var uploadId = identity(directKey, checksum, StorageWriteObligation.Mode.PRESIGNED, expiry);
                var upload = storage.createPresignedUpload(execution, operation(FileStorageOperation.Action.SIGN_UPLOAD, uploadId, target, context),
                        new PresignedUploadRequest("FILE", directKey, "text/plain", 3L, checksum, expiry));
                var signedPut = HttpRequest.newBuilder(upload.uploadUrl()).timeout(Duration.ofSeconds(5));
                upload.headers().forEach(signedPut::header);
                var uploaded = http.send(signedPut.PUT(HttpRequest.BodyPublishers.ofString("abc")).build(), HttpResponse.BodyHandlers.discarding());
                assertThat(uploaded.statusCode()).isEqualTo(200);
                assertThat(storage.getObjectBounded(execution, operation(FileStorageOperation.Action.READ, uploadId, target, context), directKey, 3).content()).isEqualTo("abc".getBytes());
                byte[] multipart = new byte[6 * 1024 * 1024];
                String multipartDigest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(multipart));
                String multipartKey = "original/multipart.bin";
                var multipartId = new StorageWriteObligation.Identity(10L, 11L, 22L, 30L, 40L, 1L, multipartKey, "FILE", "FIXTURE", "10", "SOURCE",
                        "application/octet-stream", (long) multipart.length, multipartDigest, StorageWriteObligation.Mode.DIRECT, null, null);
                storage.putObject(execution, operation(FileStorageOperation.Action.WRITE, multipartId, target, context),
                        new PutObjectRequest("FILE", multipartKey, "application/octet-stream", (long) multipart.length, multipartDigest, new ByteArrayInputStream(multipart)));
                assertThat(storage.getObjectBounded(execution, operation(FileStorageOperation.Action.READ, multipartId, target, context), multipartKey, multipart.length).content())
                        .isEqualTo(multipart);
                assertThat(storage.getObjectMetadata(execution, operation(FileStorageOperation.Action.STAT, multipartId, target, context), multipartKey).checksumSha256())
                        .isEqualTo(multipartDigest);
                storage.deleteObject(execution, operation(FileStorageOperation.Action.DELETE, multipartId, target, context), multipartKey);
                storage.deleteObject(execution, operation(FileStorageOperation.Action.DELETE, identity, target, context), key);
                storage.deleteObject(execution, operation(FileStorageOperation.Action.DELETE, uploadId, target, context), directKey);
                assertThatThrownBy(() -> storage.getObjectMetadata(execution, operation(FileStorageOperation.Action.STAT, identity, target, context), key))
                        .isInstanceOf(io.saasforge.file.application.FileStorageException.class);
            } finally { scheduler.shutdown(); }
        }
    }

    private static StorageWriteObligation.Identity identity(String key, String checksum, StorageWriteObligation.Mode mode, Instant expiry) {
        return new StorageWriteObligation.Identity(1L, 11L, 22L, 3L, 4L, 1L, key, "FILE", "FIXTURE", "1", "SOURCE",
                "text/plain", 3L, checksum, mode, expiry, null);
    }
    private static FileStorageOperation operation(FileStorageOperation.Action action, StorageWriteObligation.Identity id, Target target, SecurityContext context) {
        var actor = StorageWriteObligation.Execution.from(context);
        var row = new StorageWriteObligation(id, target, actor, StorageWriteObligation.WireResult.NONE, null, null, null, null, null,
                null, null, null, StorageWriteObligation.Ownership.UNADOPTED, null, null, Instant.now());
        return StorageOperationFixture.operation(action, actor, row, null, null);
    }
    private static StorageManagedCredentialPort material(String access, String secret) {
        return (execution, operation, target) -> new StorageManagedCredentialPort.Lease() {
            @Override public StorageManagedCredentialPort.Generation generation() { return new StorageManagedCredentialPort.Generation(1L, 1, 1, 1); }
            @Override public <T> T withAws(StorageManagedCredentialPort.AwsUse<T> action) {
                char[] chars = secret.toCharArray();
                try { return action.use(access, chars, null, new StorageManagedCredentialPort.Validity(Instant.now().plusSeconds(60), Instant.now().plusSeconds(300))); }
                finally { Arrays.fill(chars, '\0'); }
            }
            @Override public <T> T withTencent(StorageManagedCredentialPort.TencentUse<T> action) { throw new AssertionError("wrong scheme"); }
        };
    }
}
