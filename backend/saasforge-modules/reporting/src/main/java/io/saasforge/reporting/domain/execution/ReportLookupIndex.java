package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportLookupIndex(Map<ReportScalar, ReportScalar> values) {
    public ReportLookupIndex { values = Collections.unmodifiableMap(new LinkedHashMap<>(Objects.requireNonNull(values))); }
    public ReportScalar resolve(ReportScalar key) { return values.getOrDefault(key, ReportScalar.nullValue()); }
}
