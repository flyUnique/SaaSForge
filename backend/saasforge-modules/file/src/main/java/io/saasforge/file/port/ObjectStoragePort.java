package io.saasforge.file.port;

public interface ObjectStoragePort {

    /** Verify actual bytes of one immutable native predecessor version under its admitted credential. */
    default LegacyUploadVerification verifyLegacyUpload(io.saasforge.file.application.FileStorageOperation operation) {
        throw new io.saasforge.file.application.FileAccessDeniedException("Predecessor upload verification unavailable");
    }

    /** The transport confirms the owner permit in its credential transaction and marks native write handoff. */
    default boolean confirmsScopedDispatch() { return false; }

    default java.util.Optional<DirectFileStorageAuthority> directFileStorageAuthority() {
        return java.util.Optional.empty();
    }

    PresignedUploadResponse createPresignedUpload(PresignedUploadRequest request);

    default PresignedUploadResponse createPresignedUpload(io.saasforge.file.application.FileStorageOperation operation, PresignedUploadRequest request) {
        throw new UnsupportedOperationException("scoped upload signing is unavailable");
    }

    void putObject(PutObjectRequest request);

    /** Scoped owner dispatch. Managed adapters must validate this proof and live credentials at final handoff. */
    default void putObject(io.saasforge.file.application.FileStorageOperation operation, PutObjectRequest request) {
        throw new UnsupportedOperationException("scoped storage writes are unavailable");
    }

    GetObjectResponse getObject(String objectKey);

    /** Strict bounded read. Existing providers must explicitly implement this capability. */
    default GetObjectResponse getObjectBounded(String objectKey, int maxBytes) {
        throw new UnsupportedOperationException("bounded object reads are unavailable");
    }

    /** Caller must close the provider-owned stream; no fallback to unbounded buffered reads. */
    default java.io.InputStream openObjectBounded(String objectKey, int maxBytes) {
        throw new UnsupportedOperationException("bounded object streams are unavailable");
    }

    ObjectMetadata getObjectMetadata(String objectKey);

    default ObjectMetadata getObjectMetadata(io.saasforge.file.application.FileStorageOperation operation, String objectKey) {
        throw new UnsupportedOperationException("scoped storage observation is unavailable");
    }

    default VerifiedUploadVersion verifyUploadVersion(io.saasforge.file.application.FileStorageOperation operation, String objectKey) {
        throw new UnsupportedOperationException("scoped versioned upload verification is unavailable");
    }

    /** Recheck publication authority in the current owner transaction without native IO. */
    default void requireBoundedUploadPublication(io.saasforge.file.application.FileStorageOperation operation,
            StorageManagedCredentialPort.CredentialRevision verifiedWith) {
        throw new UnsupportedOperationException("scoped versioned upload publication is unavailable");
    }

    PresignedAccessResponse createPresignedAccess(PresignedAccessRequest request);

    default GetObjectResponse getObject(io.saasforge.file.application.FileStorageOperation operation, String objectKey) {
        throw new UnsupportedOperationException("scoped storage reads are unavailable");
    }
    default GetObjectResponse getObjectBounded(io.saasforge.file.application.FileStorageOperation operation, String objectKey, int maxBytes) {
        throw new UnsupportedOperationException("scoped bounded storage reads are unavailable");
    }
    default java.io.InputStream openObjectBounded(io.saasforge.file.application.FileStorageOperation operation, String objectKey, int maxBytes) {
        throw new UnsupportedOperationException("scoped bounded storage streams are unavailable");
    }
    default PresignedAccessResponse createPresignedAccess(io.saasforge.file.application.FileStorageOperation operation, PresignedAccessRequest request) {
        throw new UnsupportedOperationException("scoped storage access signing is unavailable");
    }
    default void deleteObject(io.saasforge.file.application.FileStorageOperation operation, String objectKey) {
        throw new UnsupportedOperationException("scoped storage cleanup is unavailable");
    }

    void deleteObject(String objectKey);
}
