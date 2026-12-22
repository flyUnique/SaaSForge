package io.saasforge.file.adapter.storage.minio;

import io.saasforge.file.adapter.storage.ClasspathObjectStorageObjects;
import io.saasforge.file.application.FileAccessAction;
import io.saasforge.file.application.FileProperties;
import io.saasforge.file.application.FileStorageException;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.ObjectStoragePort;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.GetPresignedObjectUrlArgs;
import io.minio.Http.Method;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.StatObjectArgs;
import io.minio.StatObjectResponse;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

public class MinioObjectStoragePort implements ObjectStoragePort, AutoCloseable {

    private static final long UNKNOWN_PART_SIZE = -1L;
    private static final String CHECKSUM_METADATA_KEY = "checksum-sha256";

    private final MinioClient client;
    private final String bucket;
    private final String nativeReadRegion;
    private final io.saasforge.file.adapter.storage.BoundedStorageDns nativeDns =
            new io.saasforge.file.adapter.storage.BoundedStorageDns();
    private final okhttp3.OkHttpClient nativeReads =
            new okhttp3.OkHttpClient.Builder()
                    .dns(nativeDns)
                    .connectionPool(new okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
                    .callTimeout(Duration.ofSeconds(30))
                    .connectTimeout(Duration.ofSeconds(2))
                    .readTimeout(Duration.ofSeconds(5))
                    .followRedirects(false)
                    .followSslRedirects(false)
                    .retryOnConnectionFailure(false)
                    .proxy(java.net.Proxy.NO_PROXY)
                    .build();

    public MinioObjectStoragePort(MinioClient client, FileProperties properties) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.bucket =
                Objects.requireNonNull(properties, "properties must not be null")
                        .getStorage()
                        .getBucket();
        this.nativeReadRegion = properties.getStorage().getMinioRegion();
    }

    @Override
    public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
        try {
            ensureBucketExists();
            String url =
                    client.getPresignedObjectUrl(
                            GetPresignedObjectUrlArgs.builder()
                                    .method(Method.PUT)
                                    .bucket(bucket)
                                    .object(request.objectKey())
                                    .expiry(expirySeconds(request.expiresAt()), TimeUnit.SECONDS)
                                    .build());
            return new PresignedUploadResponse(
                    URI.create(url),
                    "PUT",
                    uploadHeaders(request.contentType()),
                    request.expiresAt());
        } catch (Exception ex) {
            throw new FileStorageException("failed to create MinIO presigned upload url", ex);
        }
    }

    @Override
    public void putObject(PutObjectRequest request) {
        try {
            ensureBucketExists();
            client.putObject(
                    PutObjectArgs.builder()
                            .bucket(bucket)
                            .object(request.objectKey())
                            .contentType(request.contentType())
                            .userMetadata(userMetadata(request.checksumSha256()))
                            .stream(request.inputStream(), request.sizeBytes(), UNKNOWN_PART_SIZE)
                            .build());
        } catch (Exception ex) {
            throw new FileStorageException("failed to put MinIO object", ex);
        }
    }

    @Override
    public GetObjectResponse getObject(String objectKey) {
        if (ClasspathObjectStorageObjects.supports(objectKey)) {
            return ClasspathObjectStorageObjects.getObject(objectKey);
        }
        try {
            StatObjectResponse stat =
                    client.statObject(
                            StatObjectArgs.builder().bucket(bucket).object(objectKey).build());
            try (var stream =
                    client.getObject(
                            GetObjectArgs.builder().bucket(bucket).object(objectKey).build())) {
                return new GetObjectResponse(
                        objectKey,
                        stat.contentType(),
                        stat.size(),
                        checksum(stat),
                        stream.readAllBytes());
            }
        } catch (Exception ex) {
            throw new FileStorageException("failed to get MinIO object", ex);
        }
    }

    @Override
    public GetObjectResponse getObjectBounded(String objectKey, int maxBytes) {
        if (maxBytes < 1 || maxBytes > 16777216)
            throw new IllegalArgumentException("invalid bounded read limit");
        if (ClasspathObjectStorageObjects.supports(objectKey))
            throw new UnsupportedOperationException("native bounded classpath read unavailable");
        if (nativeReadRegion == null || !nativeReadRegion.matches("[a-z0-9-]{1,64}"))
            throw new FileStorageException("native MinIO region is unavailable", null);
        okhttp3.Call call = null;
        okhttp3.Response response = null;
        try {
            // Explicit region makes signing local, bypassing the SDK's optional region discovery.
            String signed =
                    client.getPresignedObjectUrl(
                            GetPresignedObjectUrlArgs.builder()
                                    .bucket(bucket)
                                    .object(objectKey)
                                    .region(nativeReadRegion)
                                    .method(Method.GET)
                                    .expiry(60)
                                    .build());
            call =
                    nativeReads.newCall(
                            new okhttp3.Request.Builder()
                                    .url(signed)
                                    .header("Range", "bytes=0-" + maxBytes)
                                    .build());
            response = call.execute();
            if ((response.code() != 200 && response.code() != 206) || response.body() == null)
                throw new java.io.IOException("native storage rejected read");
            byte[] bytes = response.body().byteStream().readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes)
                throw new java.io.IOException("native object exceeds limit");
            return new GetObjectResponse(
                    objectKey,
                    response.header("Content-Type"),
                    (long) bytes.length,
                    response.header("x-amz-meta-checksum-sha256"),
                    bytes);
        } catch (Exception failure) {
            if (call != null) call.cancel();
            // SDK/network exception messages may contain the signed URL. Never retain them in a
            // public/logged exception.
            throw new FileStorageException("failed bounded MinIO read", null);
        } finally {
            if (response != null) response.close();
        }
    }

    @Override
    public void close() {
        nativeReads.dispatcher().cancelAll();
        nativeDns.close();
        nativeReads.connectionPool().evictAll();
        nativeReads.dispatcher().executorService().shutdown();
    }

    @Override
    public java.io.InputStream openObjectBounded(String objectKey, int maxBytes) {
        if (maxBytes < 1 || maxBytes > 128 * 1024 * 1024)
            throw new IllegalArgumentException("invalid bounded stream limit");
        if (ClasspathObjectStorageObjects.supports(objectKey))
            throw new UnsupportedOperationException("native bounded classpath stream unavailable");
        if (nativeReadRegion == null || !nativeReadRegion.matches("[a-z0-9-]{1,64}"))
            throw new FileStorageException("native MinIO region is unavailable", null);
        okhttp3.Call call = null;
        okhttp3.Response response = null;
        try {
            String signed = client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder()
                    .bucket(bucket).object(objectKey).region(nativeReadRegion).method(Method.GET).expiry(60).build());
            call = nativeReads.newCall(new okhttp3.Request.Builder().url(signed)
                    .header("Range", "bytes=0-" + maxBytes).build());
            response = call.execute();
            if ((response.code() != 200 && response.code() != 206) || response.body() == null)
                throw new java.io.IOException("native storage rejected read");
            var opened = response;
            var started = call;
            return new io.saasforge.file.adapter.storage.BoundedStorageInputStream(
                    opened.body().byteStream(), maxBytes, () -> {
                        started.cancel();
                        opened.close();
                    });
        } catch (Exception unavailable) {
            if (call != null) call.cancel();
            if (response != null) response.close();
            throw new FileStorageException("failed bounded MinIO stream", null);
        }
    }

    @Override
    public ObjectMetadata getObjectMetadata(String objectKey) {
        if (ClasspathObjectStorageObjects.supports(objectKey)) {
            return ClasspathObjectStorageObjects.getObjectMetadata(objectKey);
        }
        try {
            StatObjectResponse response =
                    client.statObject(
                            StatObjectArgs.builder().bucket(bucket).object(objectKey).build());
            return new ObjectMetadata(
                    objectKey, response.contentType(), response.size(), checksum(response));
        } catch (Exception ex) {
            throw new FileStorageException("failed to read MinIO object metadata", ex);
        }
    }

    @Override
    public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
        try {
            Method method = request.action() == FileAccessAction.DOWNLOAD ? Method.GET : Method.GET;
            String url =
                    client.getPresignedObjectUrl(
                            GetPresignedObjectUrlArgs.builder()
                                    .method(method)
                                    .bucket(bucket)
                                    .object(request.objectKey())
                                    .expiry(expirySeconds(request.expiresAt()), TimeUnit.SECONDS)
                                    .build());
            return new PresignedAccessResponse(
                    URI.create(url), method.name(), Map.of(), request.expiresAt());
        } catch (Exception ex) {
            throw new FileStorageException("failed to create MinIO presigned access url", ex);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        try {
            client.removeObject(
                    RemoveObjectArgs.builder().bucket(bucket).object(objectKey).build());
        } catch (Exception ex) {
            throw new FileStorageException("failed to delete MinIO object", ex);
        }
    }

    private void ensureBucketExists() throws Exception {
        boolean exists = client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build());
        if (!exists) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        }
    }

    private static int expirySeconds(Instant expiresAt) {
        long seconds = Duration.between(Instant.now(), expiresAt).toSeconds();
        if (seconds < 1) {
            return 1;
        }
        return Math.toIntExact(Math.min(seconds, Integer.MAX_VALUE));
    }

    private static Map<String, String> uploadHeaders(String contentType) {
        if (contentType == null || contentType.isBlank()) {
            return Map.of();
        }
        return Map.of("Content-Type", contentType);
    }

    private static Map<String, String> userMetadata(String checksumSha256) {
        if (checksumSha256 == null || checksumSha256.isBlank()) {
            return Map.of();
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(CHECKSUM_METADATA_KEY, checksumSha256);
        return metadata;
    }

    private static String checksum(StatObjectResponse response) {
        String value = response.userMetadata().getFirst(CHECKSUM_METADATA_KEY);
        if (value != null) {
            return value;
        }
        return response.userMetadata().getFirst("x-amz-meta-" + CHECKSUM_METADATA_KEY);
    }
}
