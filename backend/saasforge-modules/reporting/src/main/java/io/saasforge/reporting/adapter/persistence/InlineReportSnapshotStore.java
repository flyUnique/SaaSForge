package io.saasforge.reporting.adapter.persistence;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.application.execution.ReportSlotPage;
import io.saasforge.reporting.application.execution.ReportRegionPage;
import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.execution.ReportSnapshotStorageType;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static io.saasforge.reporting.adapter.persistence.ReportSnapshotFiles.sha256;

public final class InlineReportSnapshotStore implements ReportSnapshotStore {

    private final ReportCanonicalJson canonicalJson;

    public InlineReportSnapshotStore(ReportCanonicalJson canonicalJson) {
        this.canonicalJson = Objects.requireNonNull(canonicalJson, "canonicalJson");
    }

    @Override
    public StoredPayload store(ReportSnapshotPayload payload, SnapshotWriteRequest request) {
        Objects.requireNonNull(request, "request");
        byte[] encoded = canonicalJson.write(Objects.requireNonNull(payload, "payload"))
                .getBytes(StandardCharsets.UTF_8);
        if (encoded.length > request.inlineCeilingBytes()) {
            throw new ReportingRuntimeException(ReportingErrorCode.LIMIT_EXCEEDED,
                    "REPORT_SNAPSHOT_INLINE_LIMIT_EXCEEDED");
        }
        return new StoredPayload(ReportSnapshotStorageType.INLINE, payload, List.of(), encoded,
                sha256(encoded), encoded.length);
    }

    @Override
    public ReportSnapshotPayload readPayload(ReportResultSnapshot snapshot) {
        ReportResultSnapshot required = Objects.requireNonNull(snapshot, "snapshot");
        if (required.storageType() != ReportSnapshotStorageType.INLINE || required.payload() == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST,
                    "REPORT_FILE_BACKED_SNAPSHOT_UNSUPPORTED");
        }
        return required.payload();
    }

    @Override
    public ReportSnapshotPayload readViewerPayload(ReportResultSnapshot snapshot) {
        return ReportSnapshotRows.viewer(canonicalJson, readPayload(snapshot));
    }

    @Override
    public ReportRegionPage pageRegion(ReportResultSnapshot snapshot, String regionKey, int pageNo, int pageSize) {
        ReportSnapshotRows.validatePage(regionKey, pageNo, pageSize);
        ReportRepeatRegionResult region = readPayload(snapshot).regionResults().get(regionKey);
        if (region == null) throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        return new ReportRegionPage(ReportSnapshotRows.page(region.rows(), pageNo, pageSize),
                region.rows().size(), pageNo, pageSize);
    }

    @Override
    public ReportSlotPage pageTable(ReportResultSnapshot snapshot, String slotKey, int pageNo, int pageSize) {
        if (slotKey == null || slotKey.isBlank()) invalidRequest();
        if (pageNo < 1 || pageSize < 1 || pageSize > 100) invalidRequest();
        ReportSlotResult slot = readPayload(snapshot).slotResults().get(slotKey);
        if (slot == null) {
            throw new ReportingRuntimeException(ReportingErrorCode.NOT_FOUND, "REPORT_NOT_FOUND");
        }
        if (slot.type() != ReportSlotType.TABLE) invalidRequest();
        List<?> rows;
        if (slot.value() instanceof ReportTable table) {
            rows = table.rows();
        } else if (slot.value() instanceof ReportRepeatRegionResult region) {
            rows = region.rows();
        } else if (slot.value() instanceof Map<?, ?> encoded) {
            rows = encodedTableRows(encoded);
        } else {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                    "REPORT_SNAPSHOT_CORRUPT");
        }
        long requestedOffset = (long) (pageNo - 1) * pageSize;
        int from = requestedOffset >= rows.size() ? rows.size() : (int) requestedOffset;
        int to = Math.min(rows.size(), from + pageSize);
        return new ReportSlotPage(rows.subList(from, to), rows.size(), pageNo, pageSize);
    }

    private List<?> encodedTableRows(Map<?, ?> encoded) {
        try {
            if (encoded.containsKey("regionKey")) {
                return canonicalJson.read(
                        canonicalJson.tree(encoded), ReportRepeatRegionResult.class).rows();
            }
            return canonicalJson.read(canonicalJson.tree(encoded), ReportTable.class).rows();
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                    "REPORT_SNAPSHOT_CORRUPT", exception);
        }
    }

    private static void invalidRequest() {
        throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
    }

}
