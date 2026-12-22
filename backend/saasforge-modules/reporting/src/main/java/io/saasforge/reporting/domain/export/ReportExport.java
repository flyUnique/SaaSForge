package io.saasforge.reporting.domain.export;

import java.time.Instant;
import io.saasforge.reporting.domain.business.ReportBusinessReference;
import java.util.Objects;

public record ReportExport(
        Long id, Long sourceAppId, Long tenantId, Long snapshotId, String idempotencyKey, ReportExportFormat format,
        ReportExportStatus status, Long asyncJobId, String fileCode, String payloadDigest,
        String errorCode, String errorMessage, Long requestedBy, Instant createdAt, Instant startedAt,
        Instant finishedAt, Instant updatedAt, Long versionNo, ReportBusinessReference businessReference, ReportExportAnnotation annotation
) {
    public ReportExport(Long id, Long sourceAppId, Long tenantId, Long snapshotId, String idempotencyKey, ReportExportFormat format,
            ReportExportStatus status, Long asyncJobId, String fileCode, String payloadDigest, String errorCode, String errorMessage,
            Long requestedBy, Instant createdAt, Instant startedAt, Instant finishedAt, Instant updatedAt, Long versionNo, ReportBusinessReference businessReference) {
        this(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, status, asyncJobId, fileCode, payloadDigest, errorCode,
                errorMessage, requestedBy, createdAt, startedAt, finishedAt, updatedAt, versionNo, businessReference, null);
    }
    public ReportExport withAnnotation(ReportExportAnnotation value) {
        requireStatus(ReportExportStatus.QUEUED);
        if (businessReference == null && value != null) throw new IllegalArgumentException("annotation requires a business export");
        return new ReportExport(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, status, asyncJobId, fileCode, payloadDigest,
                errorCode, errorMessage, requestedBy, createdAt, startedAt, finishedAt, updatedAt, versionNo, businessReference, value);
    }
    public ReportExport(Long id, Long sourceAppId, Long tenantId, Long snapshotId, String idempotencyKey, ReportExportFormat format,
                        ReportExportStatus status, Long asyncJobId, String fileCode, String payloadDigest, String errorCode,
                        String errorMessage, Long requestedBy, Instant createdAt, Instant startedAt, Instant finishedAt, Instant updatedAt, Long versionNo) {
        this(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, status, asyncJobId, fileCode, payloadDigest,
                errorCode, errorMessage, requestedBy, createdAt, startedAt, finishedAt, updatedAt, versionNo, null);
    }

    public ReportExport {
        requireId(id, "id"); requireId(sourceAppId, "sourceAppId"); requireId(tenantId, "tenantId");
        requireId(snapshotId, "snapshotId"); requireId(asyncJobId, "asyncJobId"); requireId(requestedBy, "requestedBy");
        if (idempotencyKey == null || idempotencyKey.isBlank()) throw new IllegalArgumentException("idempotencyKey is required");
        Objects.requireNonNull(format, "format"); Objects.requireNonNull(status, "status");
        Objects.requireNonNull(createdAt, "createdAt"); Objects.requireNonNull(updatedAt, "updatedAt");
        if (versionNo == null || versionNo < 0) throw new IllegalArgumentException("versionNo must not be negative");
    }

    public static ReportExport queued(Long id, Long sourceAppId, Long tenantId, Long snapshotId,
                                      String idempotencyKey, ReportExportFormat format, Long asyncJobId, Long requestedBy, Instant now) {
        return new ReportExport(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, ReportExportStatus.QUEUED,
                asyncJobId, null, null, null, null, requestedBy, now, null, null, now, 0L);
    }

    public static ReportExport queued(Long id, Long sourceAppId, Long tenantId, Long snapshotId,
            String idempotencyKey, ReportExportFormat format, Long asyncJobId, Long requestedBy, Instant now, ReportBusinessReference reference) {
        return new ReportExport(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, ReportExportStatus.QUEUED,
                asyncJobId, null, null, null, null, requestedBy, now, null, null, now, 0L, reference);
    }

    public ReportExport start(Instant now) { requireStatus(ReportExportStatus.QUEUED); return copy(ReportExportStatus.RUNNING, null, null, null, now, null, now); }
    public ReportExport succeed(String code, String digest, Instant now) { requireStatus(ReportExportStatus.RUNNING); return copy(ReportExportStatus.SUCCEEDED, code, digest, null, startedAt, now, now); }
    public ReportExport fail(String code, String message, Instant now) { requireStatus(ReportExportStatus.RUNNING); return copy(ReportExportStatus.FAILED, null, null, code, startedAt, now, now, message); }
    public ReportExport cancel(Instant now) { if (status != ReportExportStatus.QUEUED && status != ReportExportStatus.RUNNING) throw new IllegalStateException("export cannot be cancelled"); return copy(ReportExportStatus.CANCELLED, null, null, null, startedAt, now, now); }
    private ReportExport copy(ReportExportStatus next, String nextFileCode, String nextDigest, String nextErrorCode, Instant nextStartedAt, Instant nextFinishedAt, Instant now) { return copy(next, nextFileCode, nextDigest, nextErrorCode, nextStartedAt, nextFinishedAt, now, null); }
    private ReportExport copy(ReportExportStatus next, String nextFileCode, String nextDigest, String nextErrorCode, Instant nextStartedAt, Instant nextFinishedAt, Instant now, String nextErrorMessage) {
        return new ReportExport(id, sourceAppId, tenantId, snapshotId, idempotencyKey, format, next, asyncJobId, nextFileCode, nextDigest,
                nextErrorCode, nextErrorMessage, requestedBy, createdAt, nextStartedAt, nextFinishedAt, now, versionNo + 1, businessReference, annotation);
    }
    private void requireStatus(ReportExportStatus expected) { if (status != expected) throw new IllegalStateException("export is not " + expected); }
    private static void requireId(Long value, String name) { if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required"); }
}
