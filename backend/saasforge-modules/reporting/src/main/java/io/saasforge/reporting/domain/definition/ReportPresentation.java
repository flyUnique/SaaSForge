package io.saasforge.reporting.domain.definition;

import tools.jackson.databind.JsonNode;

import java.util.Objects;

public record ReportPresentation(
        ReportViewType viewType,
        String rendererKey,
        String rendererContractVersion,
        JsonNode rendererConfig
) {

    public ReportPresentation {
        viewType = Objects.requireNonNull(viewType, "viewType");
        if (rendererConfig != null && rendererConfig.isNull()) {
            rendererConfig = null;
        }
        if (viewType == ReportViewType.WORKBOOK) {
            if (rendererKey != null || rendererContractVersion != null || rendererConfig != null) {
                throw new IllegalArgumentException("WORKBOOK presentation must not have renderer details");
            }
        } else {
            if (rendererKey == null || !rendererKey.matches("[a-z][a-z0-9_]{0,63}")) {
                throw new IllegalArgumentException("rendererKey must match [a-z][a-z0-9_]{0,63}");
            }
            if (rendererContractVersion == null || rendererContractVersion.isBlank()) {
                throw new IllegalArgumentException("rendererContractVersion is required");
            }
            if (rendererConfig == null || !rendererConfig.isObject()) {
                throw new IllegalArgumentException("rendererConfig must be an object");
            }
        }
    }

    public ReportPresentation(ReportViewType viewType, String rendererKey) {
        this(viewType, rendererKey, null, null);
    }

    public static ReportPresentation workbook() {
        return new ReportPresentation(ReportViewType.WORKBOOK, null, null, null);
    }

    public static ReportPresentation custom(
            String rendererKey,
            String rendererContractVersion,
            JsonNode rendererConfig
    ) {
        return new ReportPresentation(ReportViewType.CUSTOM, rendererKey, rendererContractVersion, rendererConfig);
    }
}
