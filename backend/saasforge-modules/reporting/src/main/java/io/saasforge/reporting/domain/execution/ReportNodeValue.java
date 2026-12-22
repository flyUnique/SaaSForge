package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;
import io.saasforge.reporting.domain.formula.ReportTable;

import java.util.Objects;

public sealed interface ReportNodeValue permits ReportNodeValue.ScalarValue, ReportNodeValue.TableValue,
        ReportNodeValue.LookupValue, ReportNodeValue.RegionValue, ReportNodeValue.SlotValue {
    record ScalarValue(ReportScalar value) implements ReportNodeValue { public ScalarValue { value = Objects.requireNonNull(value); } }
    record TableValue(ReportTable value) implements ReportNodeValue { public TableValue { value = Objects.requireNonNull(value); } }
    record LookupValue(ReportLookupIndex value) implements ReportNodeValue { public LookupValue { value = Objects.requireNonNull(value); } }
    record RegionValue(ReportRepeatRegionResult value) implements ReportNodeValue { public RegionValue { value = Objects.requireNonNull(value); } }
    record SlotValue(ReportSlotResult value) implements ReportNodeValue { public SlotValue { value = Objects.requireNonNull(value); } }
}
