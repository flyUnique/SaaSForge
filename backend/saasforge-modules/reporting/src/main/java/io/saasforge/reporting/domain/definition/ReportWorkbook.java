package io.saasforge.reporting.domain.definition;
import java.util.List;
import java.util.Objects;
public record ReportWorkbook(List<ReportSheetDefinition> sheets) {
    public ReportWorkbook { sheets = List.copyOf(Objects.requireNonNull(sheets, "sheets")); ReportDefinitionContract.validateWorkbook(sheets); }
}
