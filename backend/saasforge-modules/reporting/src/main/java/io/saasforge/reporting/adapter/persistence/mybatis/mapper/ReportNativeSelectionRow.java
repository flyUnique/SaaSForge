package io.saasforge.reporting.adapter.persistence.mybatis.mapper;

import io.saasforge.reporting.application.compilation.ReportDependencySelections;
import io.saasforge.reporting.domain.plan.ReportDependencyType;

/** Typed persistence boundary for an immutable native publication dependency choice. */
public record ReportNativeSelectionRow(ReportDependencyType dependencyType, Long dependencyVersionId,
        ReportDependencySelections.Selection selection) {
    public ReportNativeSelectionRow {
        new ReportDependencySelections.Reference(dependencyType, dependencyVersionId);
        java.util.Objects.requireNonNull(selection, "selection");
    }
}
