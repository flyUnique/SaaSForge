package io.saasforge.reporting.domain.execution;

import io.saasforge.common.crypto.Sha256Digests;
import java.time.Instant;
import java.util.Objects;

public final class ReportResultSnapshot {

    private final Long id;
    private final Long sourceAppId;
    private final Long tenantId;
    private final Long executionId;
    private final Long reportDefinitionId;
    private final Long reportVersionId;
    private final ReportSnapshotStorageType storageType;
    private final ReportSnapshotManifest manifest;
    private final ReportSnapshotPayload payload;
    private final String payloadDigest;
    private final long encodedPayloadBytes;
    private final Instant createdAt;

    private ReportResultSnapshot(Long id, Long sourceAppId, Long tenantId, Long executionId, Long reportDefinitionId,
                                 Long reportVersionId, ReportSnapshotStorageType storageType, ReportSnapshotManifest manifest,
                                 ReportSnapshotPayload payload, String payloadDigest, long encodedPayloadBytes, Instant createdAt) {
        this.id = requireId(id, "id");
        this.sourceAppId = requireId(sourceAppId, "sourceAppId");
        this.tenantId = requireId(tenantId, "tenantId");
        this.executionId = requireId(executionId, "executionId");
        this.reportDefinitionId = requireId(reportDefinitionId, "reportDefinitionId");
        this.reportVersionId = requireId(reportVersionId, "reportVersionId");
        this.storageType = Objects.requireNonNull(storageType, "storageType");
        this.manifest = Objects.requireNonNull(manifest, "manifest");
        this.payload = payload;
        if (payloadDigest == null || payloadDigest.isBlank()) throw new IllegalArgumentException("payloadDigest is required");
        this.payloadDigest = payloadDigest;
        if (encodedPayloadBytes < 0) throw new IllegalArgumentException("encodedPayloadBytes must not be negative");
        this.encodedPayloadBytes = encodedPayloadBytes;
        this.createdAt = Objects.requireNonNull(createdAt, "createdAt");
    }

    public static ReportResultSnapshot inline(Long id, ReportExecution execution, ReportSnapshotManifest manifest,
                                              ReportSnapshotPayload payload, byte[] encodedPayload, Instant createdAt,
                                              long inlinePayloadCeilingBytes) {
        Objects.requireNonNull(execution, "execution");
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(payload, "payload");
        encodedPayload = Objects.requireNonNull(encodedPayload, "encodedPayload").clone();
        if (execution.status() != ReportExecutionStatus.SUCCEEDED) {
            throw new IllegalStateException("Only SUCCEEDED ReportExecution can create a snapshot");
        }
        if (execution.snapshotId() != null) {
            throw new IllegalStateException("Report execution already has a snapshot");
        }
        long encodedPayloadBytes = encodedPayload.length;
        if (encodedPayloadBytes > inlinePayloadCeilingBytes) {
            throw new IllegalArgumentException("inline snapshot exceeds " + inlinePayloadCeilingBytes + " bytes");
        }
        if (encodedPayloadBytes != manifest.encodedPayloadBytes()) {
            throw new IllegalArgumentException("snapshot payload bytes do not match manifest");
        }
        requireMatchingIdentity(execution, manifest);
        String payloadDigest = sha256(encodedPayload);
        return new ReportResultSnapshot(id, execution.sourceAppId(), execution.tenantId(), execution.id(),
                execution.reportDefinitionId(), execution.reportVersionId(), ReportSnapshotStorageType.INLINE,
                manifest, payload, payloadDigest, encodedPayloadBytes, createdAt);
    }

    public static ReportResultSnapshot fileBacked(Long id, ReportExecution execution, ReportSnapshotManifest manifest,
                                                  String payloadDigest, Instant createdAt) {
        Objects.requireNonNull(execution, "execution");
        Objects.requireNonNull(manifest, "manifest");
        if (execution.status() != ReportExecutionStatus.SUCCEEDED) {
            throw new IllegalStateException("Only SUCCEEDED ReportExecution can create a snapshot");
        }
        if (execution.snapshotId() != null) {
            throw new IllegalStateException("Report execution already has a snapshot");
        }
        if (manifest.externalPayloads().isEmpty()) {
            throw new IllegalArgumentException("file-backed snapshot requires external payloads");
        }
        requireMatchingIdentity(execution, manifest);
        return new ReportResultSnapshot(id, execution.sourceAppId(), execution.tenantId(), execution.id(),
                execution.reportDefinitionId(), execution.reportVersionId(), ReportSnapshotStorageType.FILE_BACKED,
                manifest, null, payloadDigest, manifest.encodedPayloadBytes(), createdAt);
    }

    public static ReportResultSnapshot restoredInline(Long id, ReportExecution execution, ReportSnapshotManifest manifest,
                                                      ReportSnapshotPayload payload, String payloadDigest,
                                                      Instant createdAt) {
        Objects.requireNonNull(execution, "execution");
        Objects.requireNonNull(manifest, "manifest");
        Objects.requireNonNull(payload, "payload");
        if (execution.status() != ReportExecutionStatus.SUCCEEDED) {
            throw new IllegalStateException("Only SUCCEEDED ReportExecution can restore a snapshot");
        }
        requireMatchingIdentity(execution, manifest);
        return new ReportResultSnapshot(id, execution.sourceAppId(), execution.tenantId(), execution.id(),
                execution.reportDefinitionId(), execution.reportVersionId(), ReportSnapshotStorageType.INLINE,
                manifest, payload, payloadDigest, manifest.encodedPayloadBytes(), createdAt);
    }

    /** Hydrates an already verified immutable persistence record without inventing an execution principal. */
    public static ReportResultSnapshot restore(Long id,ReportSnapshotManifest manifest,ReportSnapshotPayload payload,String payloadDigest,Instant createdAt) {
        return new ReportResultSnapshot(id,manifest.sourceAppId(),manifest.tenantId(),manifest.executionId(),manifest.reportDefinitionId(),manifest.reportVersionId(),
                payload==null?ReportSnapshotStorageType.FILE_BACKED:ReportSnapshotStorageType.INLINE,manifest,payload,payloadDigest,manifest.encodedPayloadBytes(),createdAt);
    }

    private static void requireMatchingIdentity(ReportExecution execution, ReportSnapshotManifest manifest) {
        if (!execution.id().equals(manifest.executionId())
                || !execution.reportDefinitionId().equals(manifest.reportDefinitionId())
                || !execution.reportVersionId().equals(manifest.reportVersionId())
                || !execution.sourceAppId().equals(manifest.sourceAppId())
                || !execution.tenantId().equals(manifest.tenantId())
                || !execution.parameterDigest().equals(manifest.parameterDigest())
                || !execution.dataScopeDigest().equals(manifest.dataScopeDigest())
                || !execution.securityDigest().equals(manifest.securityDigest())) {
            throw new IllegalArgumentException("snapshot execution identity does not match execution");
        }
    }

    private static String sha256(byte[] encodedPayload) {
        return Sha256Digests.bytes(encodedPayload);
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        return value;
    }

    public Long id() { return id; }
    public Long sourceAppId() { return sourceAppId; }
    public Long tenantId() { return tenantId; }
    public Long executionId() { return executionId; }
    public Long reportDefinitionId() { return reportDefinitionId; }
    public Long reportVersionId() { return reportVersionId; }
    public ReportSnapshotStorageType storageType() { return storageType; }
    public ReportSnapshotManifest manifest() { return manifest; }
    public ReportSnapshotPayload payload() { return payload; }
    public String payloadDigest() { return payloadDigest; }
    public long encodedPayloadBytes() { return encodedPayloadBytes; }
    public Instant createdAt() { return createdAt; }
}
