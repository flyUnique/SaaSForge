package io.saasforge.reporting.application.export;

import io.saasforge.reporting.application.port.ReportSnapshotStore;
import io.saasforge.reporting.application.port.ReportSpreadsheetPort;
import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportCellStyle;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportMergedRange;
import io.saasforge.reporting.domain.definition.ReportRepeatBand;
import io.saasforge.reporting.domain.definition.ReportRepeatRegion;
import io.saasforge.reporting.domain.definition.ReportSheetDefinition;
import io.saasforge.reporting.domain.export.ReportExportAnnotation;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportResultSnapshot;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.function.Function;

public final class ReportWorkbookXlsxAssembler {

    private static final int MAXIMUM_EXCEL_COLUMN_WIDTH = 255 * 256;

    private final ReportSpreadsheetPort spreadsheets;
    private final ReportSnapshotStore snapshots;

    public ReportWorkbookXlsxAssembler(
            ReportSpreadsheetPort spreadsheets,
            ReportSnapshotStore snapshots
    ) {
        this.spreadsheets = spreadsheets;
        this.snapshots = snapshots;
    }

    public ReportSpreadsheetPort.Workbook assemble(
            ReportDefinitionPayload definition,
            ReportResultSnapshot snapshot
    ) {
        ReportSpreadsheetPort.StreamingWorkbook workbook = streamingWorkbook(definition, snapshot);
        List<ReportSpreadsheetPort.Sheet> sheets = workbook.sheets().stream()
                .map(ReportWorkbookXlsxAssembler::materialize)
                .toList();
        return new ReportSpreadsheetPort.Workbook(workbook.filenamePrefix(), sheets);
    }

    public ReportSpreadsheetPort.GeneratedWorkbook write(
            ReportDefinitionPayload definition,
            ReportResultSnapshot snapshot
    ) {
        return spreadsheets.write(streamingWorkbook(definition, snapshot));
    }

    public ReportSpreadsheetPort.Workbook assemble(ReportDefinitionPayload definition, ReportResultSnapshot snapshot,
            io.saasforge.reporting.domain.export.ReportExportAnnotation annotation) {
        var workbook = annotated(streamingWorkbook(definition, snapshot), annotation);
        return new ReportSpreadsheetPort.Workbook(workbook.filenamePrefix(), workbook.sheets().stream().map(ReportWorkbookXlsxAssembler::materialize).toList());
    }
    public ReportSpreadsheetPort.GeneratedWorkbook write(ReportDefinitionPayload definition, ReportResultSnapshot snapshot,
            io.saasforge.reporting.domain.export.ReportExportAnnotation annotation) {
        return spreadsheets.write(annotated(streamingWorkbook(definition, snapshot), annotation));
    }
    public ReportSpreadsheetPort.GeneratedWorkbook writeExport(ReportDefinitionPayload definition, ReportResultSnapshot snapshot,
            ReportExportAnnotation annotation, ReportExportAttempt attempt) {
        var workbook = annotated(streamingWorkbook(definition, snapshot, snapshots.readExportPayload(snapshot, attempt)), annotation);
        return attempt.managedOutput() ? spreadsheets.write(workbook, snapshot.createdAt()) : spreadsheets.write(workbook);
    }

    public ReportSpreadsheetPort.Workbook assembleFromPayload(ReportDefinitionPayload definition, ReportResultSnapshot snapshot,
            ReportSnapshotPayload payload, ReportExportAnnotation annotation) {
        var workbook = annotated(streamingWorkbook(definition, snapshot, payload), annotation);
        return new ReportSpreadsheetPort.Workbook(workbook.filenamePrefix(),
                workbook.sheets().stream().map(ReportWorkbookXlsxAssembler::materialize).toList());
    }

    private static ReportSpreadsheetPort.StreamingWorkbook annotated(ReportSpreadsheetPort.StreamingWorkbook workbook,
            io.saasforge.reporting.domain.export.ReportExportAnnotation annotation) {
        if (annotation == null) return workbook;
        var style = new ReportSpreadsheetPort.Style(null, false, false, "LEFT", "TOP", null, null,
                8, "#64748b", null, null, null, null);
        return new ReportSpreadsheetPort.StreamingWorkbook(workbook.filenamePrefix(), workbook.sheets().stream().map(sheet -> {
            int lastColumn = sheet.columnWidths().keySet().stream().mapToInt(Integer::intValue).max().orElse(0);
            return new ReportSpreadsheetPort.StreamingSheet(sheet.name(), consumer -> {
                consumer.accept(new ReportSpreadsheetPort.Row(0, 18f, List.of(new ReportSpreadsheetPort.Cell(0, annotation.text(), style))));
                sheet.rows().readRows(row -> consumer.accept(new ReportSpreadsheetPort.Row(row.index() + 1, row.height(), row.cells())));
            }, sheet.columnWidths(), () -> {
                var merges = new ArrayList<ReportSpreadsheetPort.Merge>();
                if (lastColumn > 0) { merges.add(new ReportSpreadsheetPort.Merge(0, 0, 0, lastColumn)); }
                sheet.merges().get().forEach(merge -> merges.add(new ReportSpreadsheetPort.Merge(merge.firstRow() + 1, merge.lastRow() + 1, merge.firstColumn(), merge.lastColumn())));
                return List.copyOf(merges);
            });
        }).toList());
    }

    private ReportSpreadsheetPort.StreamingWorkbook streamingWorkbook(
            ReportDefinitionPayload definition,
            ReportResultSnapshot snapshot
    ) {
        return streamingWorkbook(definition, snapshot, snapshots.readPayload(snapshot));
    }

    private static ReportSpreadsheetPort.StreamingWorkbook streamingWorkbook(ReportDefinitionPayload definition,
            ReportResultSnapshot snapshot, ReportSnapshotPayload payload) {
        if (payload == null) {
            payload = new ReportSnapshotPayload(Map.of(), Map.of(), Map.of());
        }
        ReportSnapshotPayload immutablePayload = payload;
        List<ReportSpreadsheetPort.StreamingSheet> sheets = definition.workbook().sheets().stream()
                .map(sheet -> streamingSheet(sheet, immutablePayload))
                .toList();
        return new ReportSpreadsheetPort.StreamingWorkbook("report-snapshot-" + snapshot.id(), sheets);
    }

    private static ReportSpreadsheetPort.Sheet materialize(ReportSpreadsheetPort.StreamingSheet sheet) {
        List<ReportSpreadsheetPort.Row> rows = new ArrayList<>();
        sheet.rows().readRows(rows::add);
        return new ReportSpreadsheetPort.Sheet(
                sheet.name(), rows, sheet.columnWidths(), sheet.merges().get());
    }

    private static ReportSpreadsheetPort.StreamingSheet streamingSheet(
            ReportSheetDefinition sheet,
            ReportSnapshotPayload payload
    ) {
        NavigableMap<Integer, List<ReportCellDefinition>> cellsByRow = cellsByRow(sheet.cells());
        SheetProjection projection = new SheetProjection(sheet, payload, cellsByRow);
        return projection.toStreamingSheet();
    }

    private static NavigableMap<Integer, List<ReportCellDefinition>> cellsByRow(
            List<ReportCellDefinition> cells
    ) {
        NavigableMap<Integer, List<ReportCellDefinition>> result = new TreeMap<>();
        for (ReportCellDefinition cell : cells) {
            result.computeIfAbsent(cell.position().rowIndex(), ignored -> new ArrayList<>())
                    .add(cell);
        }
        return result;
    }

    private static final class SheetProjection {

        private final ReportSheetDefinition sheet;
        private final ReportSnapshotPayload payload;
        private final NavigableMap<Integer, List<ReportCellDefinition>> cellsByRow;
        private final Map<Integer, List<Integer>> projectedRows = new LinkedHashMap<>();
        private final List<ReportSpreadsheetPort.Merge> pairedMerges = new ArrayList<>();
        private final java.util.Set<String> pairedCellKeys = new java.util.HashSet<>();

        private SheetProjection(
                ReportSheetDefinition sheet,
                ReportSnapshotPayload payload,
                NavigableMap<Integer, List<ReportCellDefinition>> cellsByRow
        ) {
            this.sheet = sheet;
            this.payload = payload;
            this.cellsByRow = cellsByRow;
        }

        private ReportSpreadsheetPort.StreamingSheet toStreamingSheet() {
            return new ReportSpreadsheetPort.StreamingSheet(
                    sheet.title(), this::readRows, columnWidths(sheet.columnWidths()), this::projectedMerges);
        }

        private void readRows(ReportSpreadsheetPort.RowConsumer consumer) {
            projectedRows.clear();
            pairedMerges.clear();
            pairedCellKeys.clear();
            java.util.Set<String> consumed = new java.util.HashSet<>();
            List<ReportRepeatRegion> regions = sheet.repeatRegions().stream()
                    .sorted(Comparator.comparingInt(ReportRepeatRegion::startRowIndex))
                    .toList();
            int sourceCursor = 0;
            int displayOffset = 0;
            for (ReportRepeatRegion region : regions) {
                if (consumed.contains(region.regionKey())) continue;
                renderOrdinary(sourceCursor, region.startRowIndex(), displayOffset, consumer);
                var pair = sheet.pairedRegions().stream().filter(candidate ->
                        candidate.leftRegionKey().equals(region.regionKey()) || candidate.rightRegionKey().equals(region.regionKey()))
                        .findFirst().orElse(null);
                int renderedHeight;
                if (pair != null) {
                    List<List<ReportSpreadsheetPort.Row>> sides = new ArrayList<>();
                    renderedHeight = 0;
                    for (String key : List.of(pair.leftRegionKey(), pair.rightRegionKey())) {
                        consumed.add(key);
                        ReportRepeatRegion side = regions.stream().filter(candidate -> candidate.regionKey().equals(key)).findFirst().orElseThrow();
                        List<ReportCellDefinition> cells = sheet.cells().stream().filter(cell ->
                                cell.position().columnIndex() >= side.layout().startColumnIndex()
                                && cell.position().columnIndex() <= side.layout().endColumnIndex()
                                && cell.position().rowIndex() >= side.startRowIndex()
                                && cell.position().rowIndex() <= side.endRowIndex()).toList();
                        java.util.Set<String> keys = cells.stream().map(ReportCellDefinition::cellKey).collect(java.util.stream.Collectors.toSet());
                        pairedCellKeys.addAll(keys);
                        ReportSheetDefinition sideSheet = new ReportSheetDefinition(sheet.sheetKey(), sheet.title(), cells,
                                sheet.columnWidths(), sheet.rowHeights(), sheet.freeze(), sheet.mergedRanges().stream()
                                .filter(merge -> keys.contains(merge.startCellKey()) && keys.contains(merge.endCellKey())).toList(), List.of(side));
                        SheetProjection projection = new SheetProjection(sideSheet, payload, cellsByRow(cells));
                        List<ReportSpreadsheetPort.Row> sideRows = new ArrayList<>();
                        renderedHeight = Math.max(renderedHeight, projection.renderRegion(side, payload.regionResults().get(key),
                                region.startRowIndex() + displayOffset, sideRows::add));
                        sides.add(sideRows);
                        pairedMerges.addAll(projection.projectedMerges());
                    }
                    ReportPairedRegionProjection.zip(sides.get(0), sides.get(1)).forEach(consumer::accept);
                } else {
                    renderedHeight = renderRegion(
                        region,
                        payload.regionResults().get(region.regionKey()),
                        region.startRowIndex() + displayOffset,
                        consumer
                );
                }
                int templateHeight = region.endRowIndex() - region.startRowIndex() + 1;
                displayOffset += renderedHeight - templateHeight;
                sourceCursor = region.endRowIndex() + 1;
            }
            renderOrdinary(sourceCursor, Integer.MAX_VALUE, displayOffset, consumer);
        }

        private void renderOrdinary(
                int sourceStart,
                int sourceEnd,
                int displayOffset,
                ReportSpreadsheetPort.RowConsumer consumer
        ) {
            NavigableMap<Integer, List<ReportCellDefinition>> range = sourceEnd == Integer.MAX_VALUE
                    ? cellsByRow.tailMap(sourceStart, true)
                    : cellsByRow.subMap(sourceStart, true, sourceEnd, false);
            for (Integer sourceRow : range.keySet()) {
                projectRow(sourceRow, sourceRow + displayOffset, this::ordinaryValue, consumer);
            }
        }

        private int renderRegion(
                ReportRepeatRegion region,
                ReportRepeatRegionResult result,
                int displayStart,
                ReportSpreadsheetPort.RowConsumer consumer
        ) {
            int groupStart = region.groupHeaderBand() == null
                    ? region.itemBand().startRowIndex()
                    : region.groupHeaderBand().startRowIndex();
            int groupEnd = region.groupFooterBand() == null
                    ? region.itemBand().endRowIndex()
                    : region.groupFooterBand().endRowIndex();
            int displayRow = renderStaticRange(
                    region.startRowIndex(), groupStart, displayStart,
                    cell -> regionValue(result, cell), consumer);

            if (result != null && !result.groups().isEmpty()) {
                for (ReportRepeatGroupResult group : result.groups()) {
                    displayRow = renderStaticRange(
                            groupStart, region.itemBand().startRowIndex(), displayRow,
                            cell -> groupValue(region, result, group, cell), consumer);
                    for (ReportRepeatRowResult row : group.rows()) {
                        displayRow = renderBand(
                                region.itemBand(), displayRow,
                                cell -> repeatValue(row, cell), consumer);
                    }
                    displayRow = renderStaticRange(
                            region.itemBand().endRowIndex() + 1, groupEnd + 1, displayRow,
                            cell -> groupValue(region, result, group, cell), consumer);
                }
            } else {
                for (ReportRepeatRowResult row : result == null ? List.<ReportRepeatRowResult>of() : result.rows()) {
                    displayRow = renderBand(
                            region.itemBand(), displayRow,
                            cell -> repeatValue(row, cell), consumer);
                }
            }

            displayRow = renderStaticRange(
                    groupEnd + 1, region.endRowIndex() + 1, displayRow,
                    cell -> regionValue(result, cell), consumer);
            return displayRow - displayStart;
        }

        private int renderBand(
                ReportRepeatBand band,
                int displayStart,
                Function<ReportCellDefinition, ReportScalar> values,
                ReportSpreadsheetPort.RowConsumer consumer
        ) {
            return renderStaticRange(
                    band.startRowIndex(), band.endRowIndex() + 1, displayStart, values, consumer);
        }

        private int renderStaticRange(
                int sourceStart,
                int sourceEnd,
                int displayStart,
                Function<ReportCellDefinition, ReportScalar> values,
                ReportSpreadsheetPort.RowConsumer consumer
        ) {
            int displayRow = displayStart;
            for (int sourceRow = sourceStart; sourceRow < sourceEnd; sourceRow++) {
                projectRow(sourceRow, displayRow++, values, consumer);
            }
            return displayRow;
        }

        private void projectRow(
                int sourceRow,
                int displayRow,
                Function<ReportCellDefinition, ReportScalar> values,
                ReportSpreadsheetPort.RowConsumer consumer
        ) {
            var definitions = cellsByRow.getOrDefault(sourceRow, List.of());
            if (!definitions.isEmpty() && definitions.stream().noneMatch(cell -> cell.style().visible())) return;
            projectedRows.computeIfAbsent(sourceRow, ignored -> new ArrayList<>()).add(displayRow);
            Double height = sheet.rowHeights().get(sourceRow);
            Float rowHeight = height == null ? null : height.floatValue();
            List<ReportSpreadsheetPort.Cell> rowCells = new ArrayList<>();
            for (ReportCellDefinition cell : cellsByRow.getOrDefault(sourceRow, List.of())) {
                rowCells.add(new ReportSpreadsheetPort.Cell(
                        cell.position().columnIndex(), cell.style().visible() ? scalar(values.apply(cell)) : null, style(cell.style())));
            }
            if (rowHeight != null || !rowCells.isEmpty()) {
                consumer.accept(new ReportSpreadsheetPort.Row(
                        displayRow, rowHeight,
                        rowCells.stream()
                                .sorted(Comparator.comparingInt(ReportSpreadsheetPort.Cell::column))
                                .toList()));
            }
        }

        private ReportScalar ordinaryValue(ReportCellDefinition cell) {
            ReportScalar value = payload.cellValues().get(cell.cellKey());
            return value == null ? staticCellValue(cell) : value;
        }

        private ReportScalar regionValue(
                ReportRepeatRegionResult result,
                ReportCellDefinition cell
        ) {
            ReportScalar value = result == null ? null : result.regionAggregates().get(cell.cellKey());
            return value == null ? ordinaryValue(cell) : value;
        }

        private ReportScalar groupValue(
                ReportRepeatRegion region,
                ReportRepeatRegionResult result,
                ReportRepeatGroupResult group,
                ReportCellDefinition cell
        ) {
            ReportScalar value = group.aggregates().get(cell.cellKey());
            if (value == null && region.groupByField() != null
                    && (region.groupByField().equals(cell.cellKey())
                    || region.groupByField().equals(cell.label()))) {
                value = group.groupValue();
            }
            return value == null ? regionValue(result, cell) : value;
        }

        private List<ReportSpreadsheetPort.Merge> projectedMerges() {
            Map<String, ReportCellDefinition> cellsByKey = new LinkedHashMap<>();
            for (ReportCellDefinition cell : sheet.cells()) {
                cellsByKey.put(cell.cellKey(), cell);
            }
            List<ReportSpreadsheetPort.Merge> merges = new ArrayList<>(pairedMerges);
            for (ReportMergedRange range : sheet.mergedRanges()) {
                if (pairedCellKeys.contains(range.startCellKey())) continue;
                ReportCellDefinition start = cellsByKey.get(range.startCellKey());
                ReportCellDefinition end = cellsByKey.get(range.endCellKey());
                if (start == null || end == null) {
                    continue;
                }
                List<Integer> firstRows = projectedRows.getOrDefault(start.position().rowIndex(), List.of());
                List<Integer> lastRows = projectedRows.getOrDefault(end.position().rowIndex(), List.of());
                if (firstRows.size() != lastRows.size()) {
                    continue;
                }
                for (int index = 0; index < firstRows.size(); index++) {
                    merges.add(new ReportSpreadsheetPort.Merge(
                            Math.min(firstRows.get(index), lastRows.get(index)),
                            Math.max(firstRows.get(index), lastRows.get(index)),
                            Math.min(start.position().columnIndex(), end.position().columnIndex()),
                            Math.max(start.position().columnIndex(), end.position().columnIndex())));
                }
            }
            return List.copyOf(merges);
        }
    }

    private static Map<Integer, Integer> columnWidths(Map<Integer, Double> widths) {
        Map<Integer, Integer> result = new LinkedHashMap<>();
        widths.forEach((column, width) -> result.put(column, Math.max(1, Math.min(
                MAXIMUM_EXCEL_COLUMN_WIDTH,
                (int) Math.round(width * 256D / 7D)))));
        return result;
    }

    private static ReportScalar repeatValue(
            ReportRepeatRowResult row,
            ReportCellDefinition cell
    ) {
        ReportScalar value = row.calculatedCells().get(cell.cellKey());
        if (value == null && cell.label() != null) {
            value = row.sourceValues().get(cell.label());
        }
        if (value == null) {
            value = row.sourceValues().get(cell.cellKey());
        }
        return value == null ? staticCellValue(cell) : value;
    }

    private static ReportScalar staticCellValue(ReportCellDefinition cell) {
        if (cell.literal() != null) {
            return cell.literal();
        }
        if (cell.kind() == ReportCellKind.LABEL && cell.label() != null) {
            return ReportScalar.text(cell.label());
        }
        return null;
    }

    private static ReportSpreadsheetPort.Style style(ReportCellStyle value) {
        return new ReportSpreadsheetPort.Style(
                value.numberFormat() == null ? value.dateFormat() : value.numberFormat(),
                value.bold(),
                value.italic(),
                value.horizontalAlignment() == null ? null : value.horizontalAlignment().name(),
                value.verticalAlignment() == null ? null : value.verticalAlignment().name(),
                value.border() == null ? null : value.border().name(),
                value.fill() == null ? null : value.fill().name(), value.fontSize(), value.fontColor(),
                value.borderTop() == null ? null : value.borderTop().name(),
                value.borderRight() == null ? null : value.borderRight().name(),
                value.borderBottom() == null ? null : value.borderBottom().name(),
                value.borderLeft() == null ? null : value.borderLeft().name()
        );
    }

    private static Object scalar(ReportScalar value) {
        if (value == null || value instanceof ReportScalar.NullValue
                || value instanceof ReportScalar.ErrorValue) {
            return null;
        }
        return switch (value) {
            case ReportScalar.NumberValue number -> number.value();
            case ReportScalar.TextValue text -> text.value();
            case ReportScalar.BooleanValue bool -> bool.value();
            case ReportScalar.DateValue date -> date.value();
            case ReportScalar.DateTimeValue dateTime -> dateTime.value();
            default -> null;
        };
    }
}
