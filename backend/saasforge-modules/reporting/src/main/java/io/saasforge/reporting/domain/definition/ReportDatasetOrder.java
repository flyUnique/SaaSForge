package io.saasforge.reporting.domain.definition;
import java.util.Objects;
public record ReportDatasetOrder(String fieldKey, ReportSortDirection direction) {
    public ReportDatasetOrder { ReportDefinitionContract.requireKey(fieldKey, "fieldKey"); direction = Objects.requireNonNull(direction, "direction"); }
}
