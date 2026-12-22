package io.saasforge.reporting.application.execution;

import io.saasforge.reporting.domain.definition.ReportCellDefinition;
import io.saasforge.reporting.domain.definition.ReportCellKind;
import io.saasforge.reporting.domain.definition.ReportDefinitionPayload;
import io.saasforge.reporting.domain.definition.ReportResultSlot;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportNodeValue;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class ReportSlotAssembler {
    public ReportSlotResult assemble(ReportResultSlot slot, ReportDefinitionPayload definition,
                                     Map<String, ReportNodeValue> nodes) {
        Objects.requireNonNull(slot, "slot");
        Objects.requireNonNull(definition, "definition");
        Objects.requireNonNull(nodes, "nodes");
        Object value = switch (slot.type()) {
            case SCALAR -> scalar(nodes, "cell:" + slot.cellKey());
            case TABLE -> table(slot, nodes);
            case CELL_RANGE -> cells(slot, definition, nodes);
            case CHART -> chart(slot, nodes);
        };
        return new ReportSlotResult(slot.slotKey(), slot.type(), value);
    }
    private static Object table(ReportResultSlot slot, Map<String, ReportNodeValue> nodes) {
        if (slot.datasetKey() != null) return tableValue(nodes, "dataset:" + slot.datasetKey());
        if (slot.regionKey() != null) return regionValue(nodes, "rowmap:" + slot.regionKey());
        return slotValue(nodes, "slot:" + slot.sourceSlotKey()).value();
    }
    private static ReportCellRangeSlotValue cells(ReportResultSlot slot, ReportDefinitionPayload definition,
                                                  Map<String, ReportNodeValue> nodes) {
        ReportCellDefinition start = cell(definition, slot.startCellKey());
        ReportCellDefinition end = cell(definition, slot.endCellKey());
        if (!start.position().sheetKey().equals(end.position().sheetKey())) {
            throw new ReportExecutionFailure("REPORT_SLOT_RANGE_SHEET", "cell range must stay on one sheet");
        }
        int firstRow = Math.min(start.position().rowIndex(), end.position().rowIndex());
        int lastRow = Math.max(start.position().rowIndex(), end.position().rowIndex());
        int firstColumn = Math.min(start.position().columnIndex(), end.position().columnIndex());
        int lastColumn = Math.max(start.position().columnIndex(), end.position().columnIndex());
        LinkedHashMap<String, ReportScalar> values = new LinkedHashMap<>();
        for (ReportCellDefinition cell : cellsInPhysicalOrder(definition, start.position().sheetKey())) {
            int row = cell.position().rowIndex();
            int column = cell.position().columnIndex();
            if (row >= firstRow && row <= lastRow && column >= firstColumn && column <= lastColumn) {
                values.put(cell.cellKey(), cellValue(cell, nodes));
            }
        }
        return new ReportCellRangeSlotValue(slot.startCellKey(), slot.endCellKey(), values);
    }
    private static List<ReportCellDefinition> cellsInPhysicalOrder(ReportDefinitionPayload definition, String sheetKey) {
        return definition.workbook().sheets().stream()
                .filter(sheet -> sheet.sheetKey().equals(sheetKey))
                .flatMap(sheet -> sheet.cells().stream())
                .sorted(Comparator
                        .comparing((ReportCellDefinition cell) -> cell.position().rowIndex())
                        .thenComparing(cell -> cell.position().columnIndex())
                        .thenComparing(ReportCellDefinition::cellKey))
                .toList();
    }
    private static Object chart(ReportResultSlot slot, Map<String, ReportNodeValue> nodes) {
        return new ReportChartSlotValue(slot.chartSpec(), slotValue(nodes, "slot:" + slot.chartSpec().tableSlotKey()).value());
    }
    private static ReportScalar cellValue(ReportCellDefinition cell, Map<String, ReportNodeValue> nodes) {
        String key = "cell:" + cell.cellKey();
        ReportNodeValue value = nodes.get(key);
        if (value != null) {
            if (value instanceof ReportNodeValue.ScalarValue scalar) {
                return scalar.value();
            }
            throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_TYPE", "slot source is not scalar: " + key);
        }
        if (cell.kind() == ReportCellKind.VALUE) {
            return cell.literal();
        }
        if (cell.kind() == ReportCellKind.LABEL) {
            if (cell.literal() != null) {
                return cell.literal();
            }
            return cell.label() == null ? ReportScalar.nullValue() : ReportScalar.text(cell.label());
        }
        throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_MISSING", "missing slot source: " + key);
    }
    private static ReportScalar scalar(Map<String, ReportNodeValue> nodes, String key) { ReportNodeValue value = node(nodes, key); if (value instanceof ReportNodeValue.ScalarValue scalar) return scalar.value(); throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_TYPE", "slot source is not scalar: " + key); }
    private static Object tableValue(Map<String, ReportNodeValue> nodes, String key) { ReportNodeValue value = node(nodes, key); if (value instanceof ReportNodeValue.TableValue table) return table.value(); throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_TYPE", "slot source is not a table: " + key); }
    private static Object regionValue(Map<String, ReportNodeValue> nodes, String key) { ReportNodeValue value = node(nodes, key); if (value instanceof ReportNodeValue.RegionValue region) return region.value(); throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_TYPE", "slot source is not a region: " + key); }
    private static ReportSlotResult slotValue(Map<String, ReportNodeValue> nodes, String key) { ReportNodeValue value = node(nodes, key); if (value instanceof ReportNodeValue.SlotValue slot) return slot.value(); throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_TYPE", "slot source is not a slot: " + key); }
    private static ReportCellDefinition cell(ReportDefinitionPayload definition, String cellKey) {
        return definition.workbook().sheets().stream()
                .flatMap(sheet -> sheet.cells().stream())
                .filter(cell -> cell.cellKey().equals(cellKey))
                .findFirst()
                .orElseThrow(() -> new ReportExecutionFailure("REPORT_SLOT_RANGE_MISSING", "missing cell: " + cellKey));
    }
    private static ReportNodeValue node(Map<String, ReportNodeValue> nodes, String key) { ReportNodeValue value = nodes.get(key); if (value == null) throw new ReportExecutionFailure("REPORT_SLOT_SOURCE_MISSING", "missing slot source: " + key); return value; }
}
