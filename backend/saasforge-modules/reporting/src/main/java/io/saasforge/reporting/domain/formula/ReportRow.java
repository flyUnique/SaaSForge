package io.saasforge.reporting.domain.formula;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportRow(Map<String, ReportScalar> values) {
    public ReportRow {
        Objects.requireNonNull(values, "values");
        LinkedHashMap<String, ReportScalar> copied = new LinkedHashMap<>();
        values.forEach((key, value) -> copied.put(Objects.requireNonNull(key, "row key"),
                Objects.requireNonNull(value, "row value")));
        values = Collections.unmodifiableMap(copied);
    }
}
