package io.saasforge.reporting.domain.definition;

import java.util.Objects;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.saasforge.reporting.domain.formula.ReportExpression;

public record ReportRepeatRegion(String regionKey, String datasetKey, String rowAlias, String rowKeyField,
                                 ReportRepeatBand headerBand, ReportRepeatBand itemBand, String groupByField,
                                 ReportRepeatBand groupHeaderBand, ReportRepeatBand groupFooterBand,
                                 ReportRepeatBand footerBand, ReportRepeatRegionLayout layout,
                                 int maximumRows, ReportOverflowPolicy overflowPolicy,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) ReportExpression rowFilter,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) ReportExpression groupByExpression) {
    public ReportRepeatRegion {
        ReportDefinitionContract.requireKey(regionKey, "regionKey");
        ReportDefinitionContract.requireKey(datasetKey, "datasetKey");
        ReportDefinitionContract.requireKey(rowAlias, "rowAlias");
        if (rowKeyField != null) ReportDefinitionContract.requireKey(rowKeyField, "rowKeyField");
        itemBand = Objects.requireNonNull(itemBand, "itemBand");
        if (groupByField != null) {
            if (groupByField.contains(",")) throw new IllegalArgumentException("groupByField must be a single field key");
            ReportDefinitionContract.requireKey(groupByField, "groupByField");
        }
        if (groupByExpression != null && groupByField == null) {
            throw new IllegalArgumentException("groupByExpression requires groupByField");
        }
        if (maximumRows <= 0) throw new IllegalArgumentException("maximumRows must be positive");
        overflowPolicy = Objects.requireNonNull(overflowPolicy, "overflowPolicy");
        if (overflowPolicy != ReportOverflowPolicy.SHIFT_DOWN) throw new IllegalArgumentException("overflowPolicy must be SHIFT_DOWN");
        validateBandOrder(headerBand, groupHeaderBand, itemBand, groupFooterBand, footerBand);
    }

    public ReportRepeatRegion(
            String regionKey,
            String datasetKey,
            String rowAlias,
            String rowKeyField,
            ReportRepeatBand headerBand,
            ReportRepeatBand itemBand,
            String groupByField,
            ReportRepeatBand groupHeaderBand,
            ReportRepeatBand groupFooterBand,
            ReportRepeatBand footerBand,
            int maximumRows,
            ReportOverflowPolicy overflowPolicy
    ) {
        this(regionKey, datasetKey, rowAlias, rowKeyField, headerBand, itemBand, groupByField,
                groupHeaderBand, groupFooterBand, footerBand, null, maximumRows, overflowPolicy);
    }

    public ReportRepeatRegion(String regionKey, String datasetKey, String rowAlias, String rowKeyField,
                              ReportRepeatBand headerBand, ReportRepeatBand itemBand, String groupByField,
                              ReportRepeatBand groupHeaderBand, ReportRepeatBand groupFooterBand,
                              ReportRepeatBand footerBand, ReportRepeatRegionLayout layout,
                              int maximumRows, ReportOverflowPolicy overflowPolicy) {
        this(regionKey, datasetKey, rowAlias, rowKeyField, headerBand, itemBand, groupByField,
                groupHeaderBand, groupFooterBand, footerBand, layout, maximumRows, overflowPolicy, null);
    }

    public ReportRepeatRegion(String regionKey, String datasetKey, String rowAlias, String rowKeyField,
                              ReportRepeatBand headerBand, ReportRepeatBand itemBand, String groupByField,
                              ReportRepeatBand groupHeaderBand, ReportRepeatBand groupFooterBand,
                              ReportRepeatBand footerBand, ReportRepeatRegionLayout layout,
                              int maximumRows, ReportOverflowPolicy overflowPolicy, ReportExpression rowFilter) {
        this(regionKey, datasetKey, rowAlias, rowKeyField, headerBand, itemBand, groupByField,
                groupHeaderBand, groupFooterBand, footerBand, layout, maximumRows, overflowPolicy, rowFilter, null);
    }

    public boolean containsColumn(int column) {
        return layout == null || (column >= layout.startColumnIndex() && column <= layout.endColumnIndex());
    }

    public boolean isGroupBandRow(int row) {
        return (groupHeaderBand != null && row >= groupHeaderBand.startRowIndex() && row <= groupHeaderBand.endRowIndex())
                || (groupFooterBand != null && row >= groupFooterBand.startRowIndex() && row <= groupFooterBand.endRowIndex());
    }

    public int startRowIndex() {
        return bands().stream().mapToInt(ReportRepeatBand::startRowIndex).min().orElseThrow();
    }

    public int endRowIndex() {
        return bands().stream().mapToInt(ReportRepeatBand::endRowIndex).max().orElseThrow();
    }

    private static void validateBandOrder(ReportRepeatBand... bands) {
        int previousEnd = -1;
        for (ReportRepeatBand band : bands) {
            if (band == null) {
                continue;
            }
            if (band.startRowIndex() <= previousEnd) {
                throw new IllegalArgumentException("RepeatRegion bands must be ordered and non-overlapping");
            }
            previousEnd = band.endRowIndex();
        }
    }

    private java.util.List<ReportRepeatBand> bands() {
        return java.util.stream.Stream.of(
                headerBand, groupHeaderBand, itemBand, groupFooterBand, footerBand
        ).filter(java.util.Objects::nonNull).toList();
    }
}
