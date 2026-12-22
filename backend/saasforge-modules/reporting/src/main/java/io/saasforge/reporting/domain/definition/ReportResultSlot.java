package io.saasforge.reporting.domain.definition;
import java.util.Objects;
public record ReportResultSlot(String slotKey, ReportSlotType type, String datasetKey, String regionKey,
                               String cellKey, String sourceSlotKey, String startCellKey, String endCellKey,
                               ReportChartSpec chartSpec) {
    public ReportResultSlot {
        ReportDefinitionContract.requireKey(slotKey, "slotKey");
        type = Objects.requireNonNull(type, "type");
        switch (type) {
            case SCALAR -> requireOnly(cellKey, "cellKey", datasetKey, regionKey, sourceSlotKey, startCellKey, endCellKey, chartSpec);
            case TABLE -> requireOne(datasetKey, regionKey, sourceSlotKey, "TABLE slot");
            case CELL_RANGE -> { requireKey(startCellKey, "startCellKey"); requireKey(endCellKey, "endCellKey"); if (datasetKey != null || regionKey != null || cellKey != null || sourceSlotKey != null || chartSpec != null) throw new IllegalArgumentException("CELL_RANGE slot requires only boundary cell keys"); }
            case CHART -> { if (chartSpec == null || datasetKey != null || regionKey != null || cellKey != null || sourceSlotKey != null || startCellKey != null || endCellKey != null) throw new IllegalArgumentException("CHART slot requires exactly one chartSpec"); }
        }
    }
    private static void requireOnly(String value, String name, Object... others) { requireKey(value, name); for (Object other : others) if (other != null) throw new IllegalArgumentException("SCALAR slot requires exactly one cellKey"); }
    private static void requireOne(String first, String second, String third, String message) { int count = (first == null ? 0 : 1) + (second == null ? 0 : 1) + (third == null ? 0 : 1); if (count != 1) throw new IllegalArgumentException(message + " requires exactly one source"); if (first != null) requireKey(first, "datasetKey"); if (second != null) requireKey(second, "regionKey"); if (third != null) requireKey(third, "sourceSlotKey"); }
    private static void requireKey(String value, String name) { ReportDefinitionContract.requireKey(value, name); }
}
