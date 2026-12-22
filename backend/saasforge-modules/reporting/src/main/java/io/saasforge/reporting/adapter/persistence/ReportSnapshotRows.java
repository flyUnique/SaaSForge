package io.saasforge.reporting.adapter.persistence;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportChartSlotValue;
import io.saasforge.reporting.domain.execution.ReportRepeatGroupResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportRepeatRowResult;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.formula.ReportRow;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class ReportSnapshotRows {

    private ReportSnapshotRows() {
    }

    static ReportSnapshotPayload viewer(ReportCanonicalJson json, ReportSnapshotPayload payload) {
        Map<String, ReportRepeatRegionResult> regions = new LinkedHashMap<>();
        payload.regionResults().forEach((key, value) -> regions.put(key, lightweightRegion(value)));
        Map<String, ReportSlotResult> slots = new LinkedHashMap<>();
        payload.slotResults().forEach((key, value) -> slots.put(key, lightweightSlot(json, value)));
        return new ReportSnapshotPayload(payload.cellValues(), regions, slots);
    }

    static ReportSlotResult lightweightSlot(ReportCanonicalJson json, ReportSlotResult slot) {
        if (slot.type() == ReportSlotType.TABLE) {
            Object value = ReportSnapshotPayloadHydrator.hydrateTableValue(json, slot.value());
            return new ReportSlotResult(slot.slotKey(), slot.type(), lightweight(value));
        }
        if (slot.type() == ReportSlotType.CHART) {
            ReportChartSlotValue chart = slot.value() instanceof ReportChartSlotValue value ? value
                    : json.read(json.tree(slot.value()), ReportChartSlotValue.class);
            return new ReportSlotResult(slot.slotKey(), slot.type(), new ReportChartSlotValue(chart.chartSpec(),
                    lightweight(ReportSnapshotPayloadHydrator.hydrateTableValue(json, chart.tableValue()))));
        }
        return slot;
    }

    static ReportSlotResult retainSlot(ReportCanonicalJson json, ReportSlotResult slot,
                                      Map<String, ReportSlotResult> slots) {
        if (slot.type() != ReportSlotType.CHART) return slot;
        ReportChartSlotValue chart = slot.value() instanceof ReportChartSlotValue value ? value
                : json.read(json.tree(slot.value()), ReportChartSlotValue.class);
        ReportSlotResult source = slots.get(chart.chartSpec().tableSlotKey());
        if (source == null || source.type() != ReportSlotType.TABLE
                || !json.write(source.value()).equals(json.write(chart.tableValue()))) return slot;
        return lightweightSlot(json, slot);
    }

    static void restoreCharts(ReportCanonicalJson json, Map<String, ReportSlotResult> slots) {
        for (ReportSlotResult slot : new ArrayList<>(slots.values())) {
            if (slot.type() != ReportSlotType.CHART) continue;
            ReportChartSlotValue chart = slot.value() instanceof ReportChartSlotValue value ? value
                    : json.read(json.tree(slot.value()), ReportChartSlotValue.class);
            Object table = ReportSnapshotPayloadHydrator.hydrateTableValue(json, chart.tableValue());
            if ((table instanceof ReportTable tableValue && tableValue.rowCount() != null)
                    || (table instanceof ReportRepeatRegionResult regionValue && regionValue.rowCount() != null)) {
                ReportSlotResult source = slots.get(chart.chartSpec().tableSlotKey());
                if (source == null || source.type() != ReportSlotType.TABLE) throw corrupt();
                slots.put(slot.slotKey(), new ReportSlotResult(slot.slotKey(), slot.type(),
                        new ReportChartSlotValue(chart.chartSpec(), source.value())));
            }
        }
    }

    static Object lightweight(Object value) {
        if (value instanceof ReportTable table) {
            return new ReportTable(table.columns(), List.of(),
                    table.rowCount() == null ? table.rows().size() : table.rowCount());
        }
        if (value instanceof ReportRepeatRegionResult region) return lightweightRegion(region);
        throw corrupt();
    }

    static ReportRepeatRegionResult lightweightRegion(ReportRepeatRegionResult region) {
        return new ReportRepeatRegionResult(region.regionKey(), List.of(), region.groups().stream()
                .map(group -> new ReportRepeatGroupResult(group.groupValue(), List.of(), group.aggregates(),
                        group.rowCount() == null ? group.rows().size() : group.rowCount()))
                .toList(), region.regionAggregates(), region.totalRows());
    }

    static List<?> rows(Object value) {
        if (value instanceof ReportTable table) return table.rows();
        if (value instanceof ReportRepeatRegionResult region) return region.rows();
        throw corrupt();
    }

    static Object slice(Object value, int from, int to) {
        if (value instanceof ReportTable table) return new ReportTable(table.columns(), table.rows().subList(from, to));
        if (value instanceof ReportRepeatRegionResult region) {
            List<ReportRepeatRowResult> rows = region.rows().subList(from, to);
            Set<ReportRepeatRowResult> selected = new HashSet<>(rows);
            List<ReportRepeatGroupResult> groups = region.groups().stream()
                    .map(group -> new ReportRepeatGroupResult(group.groupValue(),
                            group.rows().stream().filter(selected::contains).toList(), group.aggregates())).toList();
            return new ReportRepeatRegionResult(region.regionKey(), rows, groups, region.regionAggregates());
        }
        throw corrupt();
    }

    static Object merge(Object metadata, List<Object> chunks) {
        if (metadata instanceof ReportTable table) {
            List<ReportRow> rows = new ArrayList<>();
            for (Object chunk : chunks) {
                if (!(chunk instanceof ReportTable part) || !part.columns().equals(table.columns())) throw corrupt();
                rows.addAll(part.rows());
            }
            return new ReportTable(table.columns(), rows);
        }
        if (metadata instanceof ReportRepeatRegionResult region) {
            List<ReportRepeatRowResult> rows = new ArrayList<>();
            List<List<ReportRepeatRowResult>> groupRows = new ArrayList<>();
            region.groups().forEach(ignored -> groupRows.add(new ArrayList<>()));
            for (Object chunk : chunks) {
                if (!(chunk instanceof ReportRepeatRegionResult part)
                        || !part.regionKey().equals(region.regionKey())
                        || !part.regionAggregates().equals(region.regionAggregates())
                        || part.groups().size() != region.groups().size()) throw corrupt();
                rows.addAll(part.rows());
                for (int index = 0; index < part.groups().size(); index++) {
                    ReportRepeatGroupResult expected = region.groups().get(index);
                    ReportRepeatGroupResult actual = part.groups().get(index);
                    if (!actual.groupValue().equals(expected.groupValue())
                            || !actual.aggregates().equals(expected.aggregates())) throw corrupt();
                    groupRows.get(index).addAll(actual.rows());
                }
            }
            List<ReportRepeatGroupResult> groups = new ArrayList<>();
            for (int index = 0; index < region.groups().size(); index++) {
                ReportRepeatGroupResult group = region.groups().get(index);
                groups.add(new ReportRepeatGroupResult(group.groupValue(), groupRows.get(index), group.aggregates()));
            }
            return new ReportRepeatRegionResult(region.regionKey(), rows, groups, region.regionAggregates());
        }
        throw corrupt();
    }

    static void validatePage(String key, int pageNo, int pageSize) {
        if (key == null || key.isBlank() || pageNo < 1 || pageSize < 1 || pageSize > 100) {
            throw new ReportingRuntimeException(ReportingErrorCode.INVALID_REQUEST, "REPORT_INVALID_REQUEST");
        }
    }

    static <T> List<T> page(List<T> rows, int pageNo, int pageSize) {
        long offset = (long) (pageNo - 1) * pageSize;
        int from = (int) Math.min(rows.size(), offset);
        return rows.subList(from, Math.min(rows.size(), from + pageSize));
    }

    static ReportingRuntimeException corrupt() {
        return new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT, "REPORT_SNAPSHOT_CORRUPT");
    }
}
