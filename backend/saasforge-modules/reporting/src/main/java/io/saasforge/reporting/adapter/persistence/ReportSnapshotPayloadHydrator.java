package io.saasforge.reporting.adapter.persistence;

import io.saasforge.reporting.application.common.ReportingErrorCode;
import io.saasforge.reporting.application.common.ReportingRuntimeException;
import io.saasforge.reporting.application.compilation.ReportCanonicalJson;
import io.saasforge.reporting.domain.definition.ReportSlotType;
import io.saasforge.reporting.domain.execution.ReportCellRangeSlotValue;
import io.saasforge.reporting.domain.execution.ReportRepeatRegionResult;
import io.saasforge.reporting.domain.execution.ReportSlotResult;
import io.saasforge.reporting.domain.execution.ReportSnapshotPayload;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class ReportSnapshotPayloadHydrator {

    private ReportSnapshotPayloadHydrator() {
    }

    public static ReportSnapshotPayload hydrate(ReportCanonicalJson canonicalJson, ReportSnapshotPayload payload) {
        Objects.requireNonNull(payload, "payload");
        Map<String, ReportSlotResult> slots = new LinkedHashMap<>();
        payload.slotResults().forEach((key, slot) -> slots.put(key, hydrateSlot(canonicalJson, slot)));
        return new ReportSnapshotPayload(payload.cellValues(), payload.regionResults(), slots);
    }

    public static ReportSlotResult hydrateSlot(ReportCanonicalJson canonicalJson, ReportSlotResult slot) {
        Objects.requireNonNull(slot, "slot");
        Object value = switch (slot.type()) {
            case TABLE -> hydrateTableValue(canonicalJson, slot.value());
            case CELL_RANGE -> hydrateCellRangeValue(canonicalJson, slot.value());
            case SCALAR, CHART -> slot.value();
        };
        return value == slot.value() ? slot : new ReportSlotResult(slot.slotKey(), slot.type(), value);
    }

    public static Object hydrateTableValue(ReportCanonicalJson canonicalJson, Object value) {
        Objects.requireNonNull(canonicalJson, "canonicalJson");
        if (value instanceof Map<?, ?> encoded) {
            if (encoded.containsKey("regionKey")) return parse(canonicalJson, encoded, ReportRepeatRegionResult.class);
            if (encoded.containsKey("columns") && encoded.containsKey("rows")) return parse(canonicalJson, encoded, ReportTable.class);
        }
        return value;
    }

    public static Object hydrateCellRangeValue(ReportCanonicalJson canonicalJson, Object value) {
        Objects.requireNonNull(canonicalJson, "canonicalJson");
        if (value instanceof Map<?, ?> encoded && encoded.containsKey("startCellKey")
                && encoded.containsKey("endCellKey") && encoded.containsKey("values")) {
            return parse(canonicalJson, encoded, ReportCellRangeSlotValue.class);
        }
        return value;
    }

    private static <T> T parse(ReportCanonicalJson canonicalJson, Map<?, ?> encoded, Class<T> type) {
        try {
            return canonicalJson.read(canonicalJson.tree(encoded), type);
        } catch (RuntimeException exception) {
            throw new ReportingRuntimeException(ReportingErrorCode.SNAPSHOT_CORRUPT,
                    "REPORT_SNAPSHOT_CORRUPT", exception);
        }
    }
}
