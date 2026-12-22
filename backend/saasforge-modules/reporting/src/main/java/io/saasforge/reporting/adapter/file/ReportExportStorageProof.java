package io.saasforge.reporting.adapter.file;

import io.saasforge.file.application.ExpectedFileBinding;
import io.saasforge.file.port.SystemFileStorageProof;
import io.saasforge.reporting.application.export.ReportExportAttempt;
import io.saasforge.reporting.domain.execution.ReportSnapshotExternalPayload;
import io.saasforge.reporting.domain.export.ReportExport;
import io.saasforge.reporting.domain.export.ReportExportFormat;

import java.util.Objects;

/** Exact File operation selected by Reporting for one current export attempt. */
public sealed interface ReportExportStorageProof extends SystemFileStorageProof {
    String WRITE_KEY_PREFIX = "report-export:";
    String OUTPUT_PURPOSE = "REPORT_EXPORT_OUTPUT";
    String RECOVERY_PURPOSE = "REPORT_EXPORT_RECOVERY";
    String SOURCE_PURPOSE = "report_export_snapshot_payload";
    String SOURCE_CONTENT_TYPE = "application/json+gzip";

    ReportExportAttempt attempt();

    record Output(ReportExportAttempt attempt, String contentType, long sizeBytes, String checksumSha256)
            implements ReportExportStorageProof {
        public Output {
            Objects.requireNonNull(attempt, "attempt");
        }
    }

    record Recovery(ReportExportAttempt attempt) implements ReportExportStorageProof {
        public Recovery {
            Objects.requireNonNull(attempt, "attempt");
        }
    }

    record SnapshotPayload(ReportExportAttempt attempt, ReportSnapshotExternalPayload payload)
            implements ReportExportStorageProof {
        public SnapshotPayload {
            Objects.requireNonNull(attempt, "attempt");
            Objects.requireNonNull(payload, "payload");
        }
    }

    static ExpectedFileBinding outputBinding(ReportExport export) {
        String role = "EXPORT_" + export.format();
        return export.businessReference() == null
                ? new ExpectedFileBinding(FileModuleReportFileAdapter.BIZ_TYPE, export.snapshotId().toString(), role)
                : new ExpectedFileBinding(ReportExportInternalArtifactBindingPolicy.BIZ_TYPE, export.id().toString(), role);
    }

    static String writeKey(ReportExport export) {
        return WRITE_KEY_PREFIX + export.sourceAppId() + ":" + export.id() + ":EXPORT_" + export.format();
    }

    static String contentType(ReportExportFormat format) {
        return switch (format) {
            case XLSX -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case PDF -> "application/pdf";
            case PNG -> "image/png";
        };
    }
}
