package io.saasforge.reporting.application.export;

import tools.jackson.databind.JsonNode;
import io.saasforge.reporting.domain.definition.ReportViewType;
import io.saasforge.reporting.domain.export.ReportExportFormat;

import java.util.Objects;

public record RenderArtifactRequest(Long sourceAppId, Long tenantId, Long snapshotId, Long reportVersionId,
                                    ReportViewType viewType, String rendererKey, String rendererContractVersion,
                                    ReportExportFormat format, String locale, String zoneId, JsonNode pageOptions, io.saasforge.reporting.domain.export.ReportExportAnnotation annotation) {
    public RenderArtifactRequest(Long sourceAppId, Long tenantId, Long snapshotId, Long reportVersionId, ReportViewType viewType,
            String rendererKey, String rendererContractVersion, ReportExportFormat format, String locale, String zoneId, JsonNode pageOptions) {
        this(sourceAppId, tenantId, snapshotId, reportVersionId, viewType, rendererKey, rendererContractVersion, format, locale, zoneId, pageOptions, null);
    }
    public RenderArtifactRequest {
        requireId(sourceAppId, "sourceAppId");
        requireId(tenantId, "tenantId");
        requireId(snapshotId, "snapshotId");
        requireId(reportVersionId, "reportVersionId");
        viewType = Objects.requireNonNull(viewType, "viewType");
        format = Objects.requireNonNull(format, "format");
        if (format == ReportExportFormat.XLSX) throw new IllegalArgumentException("artifact rendering supports PDF and PNG only");
        locale = requireText(locale, "locale");
        zoneId = requireText(zoneId, "zoneId");
        pageOptions = Objects.requireNonNull(pageOptions, "pageOptions");
    }

    private static void requireId(Long value, String name) {
        if (value == null || value <= 0) throw new IllegalArgumentException(name + " is required");
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " is required");
        return value;
    }
}
