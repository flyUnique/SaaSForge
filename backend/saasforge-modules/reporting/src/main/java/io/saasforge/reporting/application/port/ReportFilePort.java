package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;

import java.util.Objects;
import java.util.Optional;

public interface ReportFilePort {

    StoredFile save(WriteRequest request);

    default boolean usesManagedExportStorage() { return false; }

    default Optional<StoredFile> recoverExport(ReportExportAttempt attempt) {
        return Optional.empty();
    }

    byte[] read(ReadRequest request);

    void deleteSnapshotPayload(DeleteRequest request);

    record DeleteRequest(Long sourceAppId, Long tenantId, Long snapshotId, Long cleanupJobId) {
        public DeleteRequest {
            requireId(sourceAppId, "sourceAppId");
            requireId(tenantId, "tenantId");
            requireId(snapshotId, "snapshotId");
            requireId(cleanupJobId, "cleanupJobId");
        }
    }

    record WriteRequest(Long sourceAppId, Long tenantId, Long snapshotId, String filename,
                        String contentType, String checksumSha256, byte[] bytes, String bizRole, ReportExportAttempt exportAttempt) {
        public WriteRequest(Long sourceAppId, Long tenantId, Long snapshotId, String filename, String contentType, String checksumSha256, byte[] bytes, String bizRole) {
            this(sourceAppId, tenantId, snapshotId, filename, contentType, checksumSha256, bytes, bizRole, null);
        }
        public WriteRequest {
            requireId(sourceAppId, "sourceAppId");
            requireId(tenantId, "tenantId");
            requireId(snapshotId, "snapshotId");
            requireText(filename, "filename");
            requireText(contentType, "contentType");
            requireText(checksumSha256, "checksumSha256");
            requireText(bizRole, "bizRole");
            if (exportAttempt != null && (!sourceAppId.equals(exportAttempt.sourceAppId())
                    || !tenantId.equals(exportAttempt.tenantId()) || !snapshotId.equals(exportAttempt.snapshotId()))) {
                throw new IllegalArgumentException("Report export attempt scope does not match");
            }
            bytes = Objects.requireNonNull(bytes, "bytes").clone();
        }

        public WriteRequest(Long sourceAppId, Long tenantId, Long snapshotId, String filename,
                            String contentType, String checksumSha256, byte[] bytes) {
            this(sourceAppId, tenantId, snapshotId, filename, contentType, checksumSha256, bytes, "PAYLOAD");
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    record ReadRequest(Long tenantId, Long sourceAppId, Long snapshotId, String fileCode, String checksumSha256,
                       ExportPayloadSource exportSource) {
        public ReadRequest(Long tenantId, Long sourceAppId, Long snapshotId, String fileCode, String checksumSha256) {
            this(tenantId, sourceAppId, snapshotId, fileCode, checksumSha256, null);
        }

        public ReadRequest {
            requireId(tenantId, "tenantId");
            requireId(sourceAppId, "sourceAppId");
            requireId(snapshotId, "snapshotId");
            requireText(fileCode, "fileCode");
            requireText(checksumSha256, "checksumSha256");
            if (exportSource != null && (!tenantId.equals(exportSource.attempt().tenantId())
                    || !sourceAppId.equals(exportSource.attempt().sourceAppId()) || !snapshotId.equals(exportSource.attempt().snapshotId())
                    || !fileCode.equals(exportSource.payload().fileCode()) || !checksumSha256.equals(exportSource.payload().checksumSha256()))) {
                throw new IllegalArgumentException("Report export source does not match the snapshot payload");
            }
        }
    }

    record ExportPayloadSource(ReportExportAttempt attempt, ReportSnapshotExternalPayload payload) {
        public ExportPayloadSource {
            Objects.requireNonNull(attempt, "attempt");
            Objects.requireNonNull(payload, "payload");
        }
    }

    record StoredFile(String fileCode, String contentType, long byteSize, String checksumSha256) {
        public StoredFile {
            requireText(fileCode, "fileCode");
            requireText(contentType, "contentType");
            if (byteSize < 0) throw new IllegalArgumentException("byteSize must not be negative");
            requireText(checksumSha256, "checksumSha256");
        }
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
    }
}
