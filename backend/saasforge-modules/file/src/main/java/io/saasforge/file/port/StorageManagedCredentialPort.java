package io.saasforge.file.port;

import io.saasforge.file.application.FileAccessDeniedException;
import io.saasforge.file.application.FileStorageOperation;
import io.saasforge.file.domain.StorageWriteObligation.Target;

import java.time.Instant;

/** File-owned native transport capability. Implemented by the App vault bridge; no generic material export. */
public interface StorageManagedCredentialPort {
    default java.util.Optional<DirectFileStorageAuthority> directFileStorageAuthority() {
        return java.util.Optional.empty();
    }

    Lease authorize(StorageCredentialExecution execution, FileStorageOperation operation, Target transportTarget);

    default void requireBoundedUploadPublication(StorageCredentialExecution execution, FileStorageOperation operation,
            CredentialRevision verifiedWith) {
        throw new UnsupportedOperationException("scoped versioned upload publication is unavailable");
    }

    record Generation(Long bindingId, long bindingGeneration, long materialVersion, long policyGeneration) { }

    /** Non-secret revisions from the credential material lease that admitted the native read. */
    record CredentialRevision(Long credentialId, long credentialVersion, long materialVersion, long credentialPolicyGeneration,
            Long bindingId, long bindingVersion, long bindingGeneration, long bindingPolicyGeneration, Instant materialExpiry) { }

    /** Material use ends within 60 seconds; an issued URL has a separate owner/material bound. */
    record Validity(Instant useDeadline, Instant grantExpiresAt, CredentialRevision credentialRevision) {
        public Validity { java.util.Objects.requireNonNull(useDeadline); java.util.Objects.requireNonNull(grantExpiresAt); }
        public Validity(Instant useDeadline, Instant grantExpiresAt) {
            this(useDeadline, grantExpiresAt, null);
        }
    }

    interface Lease {
        Generation generation();
        <T> T withAws(AwsUse<T> operation);
        <T> T withTencent(TencentUse<T> operation);

        /** Retain exact admission evidence for the owner transaction after the native read. */
        default LegacyUploadVerification verifyLegacyMinioUpload(AwsUse<String> verifier) {
            throw new FileAccessDeniedException("Predecessor upload verification unavailable");
        }
    }
    @FunctionalInterface interface AwsUse<T> {
        T use(String accessKeyId, char[] secretKey, char[] sessionToken, Validity validity);
    }
    @FunctionalInterface interface TencentUse<T> {
        T use(String secretId, char[] secretKey, char[] sessionToken, Validity validity);
    }
}
