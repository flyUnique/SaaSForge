package io.saasforge.reporting.domain.plan;

import java.util.List;
import java.util.Objects;

public record ReportCompilationResult(CompiledReportPlan plan, String definitionContentDigest, String compiledPlanDigest,
                                      List<ReportDependency> dependencies, List<ReportValidationIssue> issues) {
    public ReportCompilationResult { dependencies = List.copyOf(Objects.requireNonNull(dependencies).stream().sorted().toList()); issues = List.copyOf(Objects.requireNonNull(issues).stream().sorted().toList()); }
    public boolean valid() { return plan != null && issues.isEmpty(); }
}
