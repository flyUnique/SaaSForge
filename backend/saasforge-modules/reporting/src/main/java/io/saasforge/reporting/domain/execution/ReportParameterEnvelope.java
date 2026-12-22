package io.saasforge.reporting.domain.execution;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public record ReportParameterEnvelope(Map<String, ReportScalar> values) {

    public ReportParameterEnvelope {
        values = Map.copyOf(new LinkedHashMap<>(Objects.requireNonNull(values, "values")));
    }
}
