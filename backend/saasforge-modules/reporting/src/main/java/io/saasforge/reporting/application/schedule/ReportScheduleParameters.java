package io.saasforge.reporting.application.schedule;

import io.saasforge.reporting.domain.formula.ReportScalar;

import java.util.Map;

record ReportScheduleParameters(Map<String, ReportScalar> parameters) {
    ReportScheduleParameters {
        parameters = Map.copyOf(parameters);
    }
}
