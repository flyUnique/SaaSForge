package io.saasforge.file.adapter.storage.tencent;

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
import com.qcloud.cos.COSClient;
import com.qcloud.cos.http.HttpMethodName;
import com.qcloud.cos.model.COSObject;
import com.qcloud.cos.model.CannedAccessControlList;
import com.qcloud.cos.model.GeneratePresignedUrlRequest;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class TencentCosObjectStoragePort implements ObjectStoragePort {

    private static final String CHECKSUM_METADATA_KEY = "checksum-sha256";
    private static final String ACL_HEADER = "x-cos-acl";

    private final COSClient client;
    private final String bucket;

    public TencentCosObjectStoragePort(COSClient client, FileProperties properties) {
        this.client = Objects.requireNonNull(client, "client must not be null");
        this.bucket =
                Objects.requireNonNull(properties, "properties must not be null")
                        .getStorage()
                        .getBucket();
    }

    @Override
    public PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request) {
        try {
            GeneratePresignedUrlRequest presignedRequest =
                    new GeneratePresignedUrlRequest(
                            bucket, request.objectKey(), HttpMethodName.PUT);
            presignedRequest.setExpiration(Date.from(request.expiresAt()));
            presignedRequest.setContentType(request.contentType());
            presignedRequest.putCustomRequestHeader(ACL_HEADER, CannedAccessControlList.Private.toString());
            return new PresignedUploadResponse(
                    client.generatePresignedUrl(presignedRequest).toURI(),
                    "PUT",
                    uploadHeaders(request.contentType()),
                    request.expiresAt());
        } catch (Exception ex) {
            throw new FileStorageException("failed to create Tencent COS presigned upload url", ex);
        }
    }

    @Override
    public void putObject(PutObjectRequest request) {
        try {
            com.qcloud.cos.model.ObjectMetadata metadata =
                    new com.qcloud.cos.model.ObjectMetadata();
            metadata.setContentType(request.contentType());
            metadata.setContentLength(request.sizeBytes());
            if (request.checksumSha256() != null && !request.checksumSha256().isBlank()) {
                metadata.addUserMetadata(CHECKSUM_METADATA_KEY, request.checksumSha256());
            }
            com.qcloud.cos.model.PutObjectRequest upload = new com.qcloud.cos.model.PutObjectRequest(
                    bucket, request.objectKey(), request.inputStream(), metadata);
            upload.setCannedAcl(CannedAccessControlList.Private);
            client.putObject(upload);
        } catch (Exception ex) {
            throw new FileStorageException("failed to put Tencent COS object", ex);
        }
    }

    @Override
    public GetObjectResponse getObject(String objectKey) {
        if (ClasspathObjectStorageObjects.supports(objectKey)) {
            return ClasspathObjectStorageObjects.getObject(objectKey);
        }
        try {
            COSObject object = client.getObject(bucket, objectKey);
            try (var stream = object.getObjectContent()) {
                byte[] content = stream.readAllBytes();
                com.qcloud.cos.model.ObjectMetadata metadata = object.getObjectMetadata();
                return new GetObjectResponse(
                        objectKey,
                        metadata.getContentType(),
                        metadata.getContentLength(),
                        metadata.getUserMetaDataOf(CHECKSUM_METADATA_KEY),
                        content);
            }
        } catch (Exception ex) {
            throw new FileStorageException("failed to get Tencent COS object", ex);
        }
    }

    @Override
    public GetObjectResponse getObjectBounded(String objectKey, int maxBytes) {
        if (maxBytes < 1 || maxBytes > 16777216)
            throw new IllegalArgumentException("invalid bounded read limit");
        if (ClasspathObjectStorageObjects.supports(objectKey))
            throw new UnsupportedOperationException("native bounded classpath read unavailable");
        var request = new com.qcloud.cos.model.GetObjectRequest(bucket, objectKey);
        request.setRange(0, maxBytes);
        com.qcloud.cos.model.COSObjectInputStream stream = null;
        try {
            var object = client.getObject(request);
            stream = object.getObjectContent();
            byte[] bytes = stream.readNBytes(maxBytes + 1);
            if (bytes.length > maxBytes)
                throw new FileStorageException("object exceeds bounded read limit", null);
            var metadata = object.getObjectMetadata();
            stream.close();
            return new GetObjectResponse(
                    objectKey,
                    metadata.getContentType(),
                    (long) bytes.length,
                    metadata.getUserMetaDataOf(CHECKSUM_METADATA_KEY),
                    bytes);
        } catch (Exception failure) {
            if (stream != null) {
                try {
                    stream.abort();
                } catch (RuntimeException abortFailure) {
                    /* Never retain provider request details. */
                }
            }
            throw new FileStorageException("failed bounded Tencent COS read", null);
        }
    }

    @Override
    public ObjectMetadata getObjectMetadata(String objectKey) {
        if (ClasspathObjectStorageObjects.supports(objectKey)) {
            return ClasspathObjectStorageObjects.getObjectMetadata(objectKey);
        }
        try {
            com.qcloud.cos.model.ObjectMetadata metadata =
                    client.getObjectMetadata(bucket, objectKey);
            return new ObjectMetadata(
                    objectKey,
                    metadata.getContentType(),
                    metadata.getContentLength(),
                    metadata.getUserMetaDataOf(CHECKSUM_METADATA_KEY));
        } catch (Exception ex) {
            throw new FileStorageException("failed to read Tencent COS object metadata", ex);
        }
    }

    @Override
    public java.io.InputStream openObjectBounded(String objectKey, int maxBytes) {
        if (maxBytes < 1 || maxBytes > 128 * 1024 * 1024)
            throw new IllegalArgumentException("invalid bounded stream limit");
        if (ClasspathObjectStorageObjects.supports(objectKey))
            throw new UnsupportedOperationException("native bounded classpath stream unavailable");
        var request = new com.qcloud.cos.model.GetObjectRequest(bucket, objectKey);
        request.setRange(0, maxBytes);
        try {
            var stream = client.getObject(request).getObjectContent();
            return new io.saasforge.file.adapter.storage.BoundedStorageInputStream(stream, maxBytes, stream::abort);
        } catch (Exception unavailable) {
            throw new FileStorageException("failed bounded Tencent COS stream", null);
        }
    }

    @Override
    public PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request) {
        try {
            HttpMethodName method =
                    request.action() == FileAccessAction.DOWNLOAD
                            ? HttpMethodName.GET
                            : HttpMethodName.GET;
            GeneratePresignedUrlRequest presignedRequest =
                    new GeneratePresignedUrlRequest(bucket, request.objectKey(), method);
            presignedRequest.setExpiration(Date.from(request.expiresAt()));
            return new PresignedAccessResponse(
                    client.generatePresignedUrl(presignedRequest).toURI(),
                    method.name(),
                    Map.of(),
                    request.expiresAt());
        } catch (Exception ex) {
            throw new FileStorageException("failed to create Tencent COS presigned access url", ex);
        }
    }

    @Override
    public void deleteObject(String objectKey) {
        try {
            client.deleteObject(bucket, objectKey);
        } catch (Exception ex) {
            throw new FileStorageException("failed to delete Tencent COS object", ex);
        }
    }

    private static Map<String, String> uploadHeaders(String contentType) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(ACL_HEADER, CannedAccessControlList.Private.toString());
        if (contentType != null && !contentType.isBlank()) {
            headers.put("Content-Type", contentType);
        }
        return headers;
    }
}
