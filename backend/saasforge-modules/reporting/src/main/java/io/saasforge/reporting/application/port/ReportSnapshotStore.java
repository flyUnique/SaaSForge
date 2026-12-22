package io.saasforge.reporting.application.port;

import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;

import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

public interface ReportSnapshotStore {

    StoredPayload store(ReportSnapshotPayload payload, SnapshotWriteRequest request);

    default long estimateExternalPayloadCount(ReportSnapshotPayload payload, SnapshotWriteRequest request) {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(request, "request");
        return 0L;
    }

    default StoredPayload store(ReportSnapshotPayload payload, SnapshotWriteRequest request,
                                Consumer<ReportSnapshotExternalPayload> completedExternalPayload) {
        Consumer<ReportSnapshotExternalPayload> requiredCallback = Objects.requireNonNull(
                completedExternalPayload, "completedExternalPayload");
        StoredPayload stored = store(payload, request);
        stored.externalPayloads().forEach(requiredCallback);
        return stored;
    }

    ReportSnapshotPayload readPayload(ReportResultSnapshot snapshot);

    default ReportSnapshotPayload readExportPayload(ReportResultSnapshot snapshot, ReportExportAttempt attempt) {
        return readPayload(snapshot);
    }

    ReportSnapshotPayload readViewerPayload(ReportResultSnapshot snapshot);

    ReportRegionPage pageRegion(ReportResultSnapshot snapshot, String regionKey, int pageNo, int pageSize);

    ReportSlotPage pageTable(ReportResultSnapshot snapshot, String slotKey, int pageNo, int pageSize);

    record SnapshotWriteRequest(Long sourceAppId, Long tenantId, Long snapshotId,
                                long inlineCeilingBytes, String filenamePrefix) {
        public SnapshotWriteRequest {
            requireId(sourceAppId, "sourceAppId");
            requireId(tenantId, "tenantId");
            requireId(snapshotId, "snapshotId");
            if (inlineCeilingBytes <= 0) throw new IllegalArgumentException("inlineCeilingBytes must be positive");
            if (filenamePrefix == null || filenamePrefix.isBlank()) {
                throw new IllegalArgumentException("filenamePrefix is required");
            }
        }

        private static void requireId(Long value, String name) {
            if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
        }
    }

    record StoredPayload(ReportSnapshotStorageType storageType, ReportSnapshotPayload inlinePayload,
                         List<ReportSnapshotExternalPayload> externalPayloads,
                         byte[] encodedManifestPayload, String payloadDigest, long encodedPayloadBytes) {
        public StoredPayload {
            if (storageType == null) throw new IllegalArgumentException("storageType is required");
            externalPayloads = List.copyOf(externalPayloads == null ? List.of() : externalPayloads);
            encodedManifestPayload = encodedManifestPayload == null ? null : encodedManifestPayload.clone();
            if (encodedManifestPayload == null) {
                throw new IllegalArgumentException("encodedManifestPayload is required");
            }
            if (payloadDigest == null || payloadDigest.isBlank()) {
                throw new IllegalArgumentException("payloadDigest is required");
            }
            if (encodedPayloadBytes < 0) throw new IllegalArgumentException("encodedPayloadBytes must not be negative");
            if (storageType == ReportSnapshotStorageType.INLINE && inlinePayload == null) {
                throw new IllegalArgumentException("inlinePayload is required for INLINE storage");
            }
            if (storageType == ReportSnapshotStorageType.FILE_BACKED && inlinePayload != null) {
                throw new IllegalArgumentException("inlinePayload must be null for FILE_BACKED storage");
            }
        }

        @Override
        public byte[] encodedManifestPayload() {
            return encodedManifestPayload.clone();
        }
    }
}
