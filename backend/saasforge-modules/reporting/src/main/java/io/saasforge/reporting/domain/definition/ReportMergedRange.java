package io.saasforge.reporting.domain.definition;
public record ReportMergedRange(String startCellKey, String endCellKey) {
    public ReportMergedRange { ReportDefinitionContract.requireKey(startCellKey, "startCellKey"); ReportDefinitionContract.requireKey(endCellKey, "endCellKey"); if (startCellKey.equals(endCellKey)) throw new IllegalArgumentException("merged range requires distinct boundary cells"); }
}
