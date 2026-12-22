package io.saasforge.reporting.domain.definition;

import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public record ReportDefinitionPayload(
        int schemaVersion,
        String title,
        List<ReportParameterDefinition> parameters,
        List<ReportDatasetBinding> datasets,
        ReportWorkbook workbook,
        List<ReportResultSlot> resultSlots,
        ReportPresentation presentation,
        ZoneId zoneId,
        Locale locale
) {

    public ReportDefinitionPayload(
            int schemaVersion,
            String title,
            List<ReportParameterDefinition> parameters,
            List<ReportDatasetBinding> datasets,
            ReportWorkbook workbook,
            List<ReportResultSlot> resultSlots,
            ReportPresentation presentation,
            ZoneId zoneId,
            Locale locale
    ) {
        if (schemaVersion != 1) throw new IllegalArgumentException("schemaVersion must be 1");
        if (title == null || title.isBlank()) throw new IllegalArgumentException("title is required");
        parameters = List.copyOf(Objects.requireNonNull(parameters, "parameters"));
        datasets = List.copyOf(Objects.requireNonNull(datasets, "datasets"));
        workbook = Objects.requireNonNull(workbook, "workbook");
        resultSlots = List.copyOf(Objects.requireNonNull(resultSlots, "resultSlots"));
        presentation = Objects.requireNonNull(presentation, "presentation");
        if (zoneId == null) throw new IllegalArgumentException("zoneId is required");
        if (locale == null) throw new IllegalArgumentException("locale is required");
        this.schemaVersion = schemaVersion;
        this.title = title;
        this.parameters = parameters;
        this.datasets = datasets;
        this.workbook = workbook;
        this.resultSlots = resultSlots;
        this.presentation = presentation;
        this.zoneId = zoneId;
        this.locale = locale;
        ReportDefinitionContract.validate(this);
    }
}
