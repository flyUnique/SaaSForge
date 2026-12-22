package io.saasforge.reporting.domain.formula;

import java.time.Instant;
import java.time.ZoneId;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public record ReportEvaluationContext(Map<String, ReportScalar> parameters, Map<String, ReportScalar> cells,
                                      ReportRow currentRow, Map<String, ReportScalar> nodeValues,
                                      ReportLookupResolver lookupResolver, Instant executionInstant,
                                      ZoneId zoneId, Locale locale) {
    public ReportEvaluationContext {
        parameters = Map.copyOf(Objects.requireNonNull(parameters, "parameters"));
        cells = ReportScalarBindings.immutable(Objects.requireNonNull(cells, "cells"));
        currentRow = Objects.requireNonNull(currentRow, "currentRow");
        nodeValues = ReportScalarBindings.immutable(Objects.requireNonNull(nodeValues, "nodeValues"));
        lookupResolver = Objects.requireNonNull(lookupResolver, "lookupResolver");
        executionInstant = Objects.requireNonNull(executionInstant, "executionInstant");
        zoneId = Objects.requireNonNull(zoneId, "zoneId");
        locale = Objects.requireNonNull(locale, "locale");
    }

    public ReportEvaluationContext withZoneId(ZoneId value) {
        return new ReportEvaluationContext(parameters, cells, currentRow, nodeValues, lookupResolver,
                executionInstant, value, locale);
    }

    public ReportEvaluationContext withLookupResolver(ReportLookupResolver value) {
        return new ReportEvaluationContext(parameters, cells, currentRow, nodeValues, value,
                executionInstant, zoneId, locale);
    }

    public ReportEvaluationContext withNodeValues(Map<String, ReportScalar> value) {
        return new ReportEvaluationContext(parameters, cells, currentRow, value, lookupResolver,
                executionInstant, zoneId, locale);
    }

    public ReportEvaluationContext withCurrentRow(ReportRow value) {
        return new ReportEvaluationContext(parameters, cells, value, nodeValues, lookupResolver,
                executionInstant, zoneId, locale);
    }

    public ReportEvaluationContext withNodeOverrides(Map<String, ReportScalar> value) {
        return withNodeValues(ReportScalarBindings.overlay(nodeValues, value));
    }

    public ReportEvaluationContext withCalculatedCell(String cellKey, ReportScalar value) {
        Objects.requireNonNull(cellKey, "cellKey");
        return new ReportEvaluationContext(parameters,
                ReportScalarBindings.overlay(cells, Map.of(cellKey, value)), currentRow,
                ReportScalarBindings.overlay(nodeValues, Map.of("cell:" + cellKey, value)),
                lookupResolver, executionInstant, zoneId, locale);
    }
}
