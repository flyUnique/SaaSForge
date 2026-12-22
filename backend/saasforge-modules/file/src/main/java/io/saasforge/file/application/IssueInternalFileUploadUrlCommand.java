package io.saasforge.file.application;

import io.saasforge.file.port.SystemFileStorageProof;

import java.time.Duration;
import java.time.Instant;

/** Actual current execution is distinct from the original reservation's binding reference. */
public record IssueInternalFileUploadUrlCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType,
        Duration ttl, Instant expiresNoLaterThan, String executionReference, String purpose, SystemFileStorageProof storageProof) {
    public IssueInternalFileUploadUrlCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType,
            Duration ttl, Instant expiresNoLaterThan, String executionReference) {
        this(tenantId, sourceAppId, fileCode, contentType, ttl, expiresNoLaterThan, executionReference, null, null);
    }

    public IssueInternalFileUploadUrlCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType, Duration ttl) {
        this(tenantId, sourceAppId, fileCode, contentType, ttl, null, null);
    }
    public IssueInternalFileUploadUrlCommand(Long tenantId, Long sourceAppId, String fileCode, String contentType,
            Duration ttl, Instant expiresNoLaterThan) {
        this(tenantId, sourceAppId, fileCode, contentType, ttl, expiresNoLaterThan, null);
    }
}
