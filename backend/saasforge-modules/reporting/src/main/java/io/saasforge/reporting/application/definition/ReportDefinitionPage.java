package io.saasforge.reporting.application.definition;

import io.saasforge.reporting.domain.definition.ReportDefinition;

import java.util.List;

public record ReportDefinitionPage(List<ReportDefinition> items, long total, int offset, int limit) {

    public ReportDefinitionPage {
        items = List.copyOf(items);
    }
}
