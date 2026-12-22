package io.saasforge.file.adapter.storage;

import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.port.GetObjectResponse;
import io.saasforge.file.port.LegacyUploadVerification;
import io.saasforge.file.port.ObjectMetadata;
import io.saasforge.file.port.PresignedAccessRequest;
import io.saasforge.file.port.PresignedAccessResponse;
import io.saasforge.file.port.PresignedUploadRequest;
import io.saasforge.file.port.PresignedUploadResponse;
import io.saasforge.file.port.PutObjectRequest;
import io.saasforge.file.port.StorageCredentialExecution;
import io.saasforge.file.port.VerifiedUploadVersion;

import java.io.InputStream;

/** Native operations bound to one immutable storage target. */
public interface ManagedNativeObjectStorage extends AutoCloseable {
    default LegacyUploadVerification verifyLegacyUpload(StorageCredentialExecution execution, FileStorageOperation operation) {
        throw new io.saasforge.file.application.FileAccessDeniedException("Predecessor upload verification unavailable");
    }
    void putObject(StorageCredentialExecution execution, FileStorageOperation operation, PutObjectRequest request);
    GetObjectResponse getObject(StorageCredentialExecution execution, FileStorageOperation operation, String key);
    GetObjectResponse getObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation, String key, int maxBytes);
    InputStream openObjectBounded(StorageCredentialExecution execution, FileStorageOperation operation, String key, int maxBytes);
    ObjectMetadata getObjectMetadata(StorageCredentialExecution execution, FileStorageOperation operation, String key);
    default VerifiedUploadVersion verifyUploadVersion(StorageCredentialExecution execution, FileStorageOperation operation, String key) {
        throw new UnsupportedOperationException("native upload version verification is unavailable");
    }
    PresignedUploadResponse createPresignedUpload(StorageCredentialExecution execution, FileStorageOperation operation, PresignedUploadRequest request);
    PresignedAccessResponse createPresignedAccess(StorageCredentialExecution execution, FileStorageOperation operation, PresignedAccessRequest request);
    void deleteObject(StorageCredentialExecution execution, FileStorageOperation operation, String key);
    @Override void close();
}
