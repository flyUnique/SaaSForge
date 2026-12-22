package io.saasforge.reporting.domain.definition;

import io.saasforge.reporting.domain.plan.CompiledReportPlan;
import io.saasforge.reporting.domain.plan.ReportCompilationResult;
import io.saasforge.reporting.domain.plan.ReportDependency;
import io.saasforge.reporting.domain.plan.ReportValidationIssue;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

public record ReportValidationResult(String definitionContentDigest, CompiledReportPlan compiledPlan,
                                     String compiledPlanDigest, List<ReportDependency> dependencies,
                                     List<ReportValidationIssue> issues, Instant validatedAt) {

    public ReportValidationResult {
        Objects.requireNonNull(definitionContentDigest, "definitionContentDigest");
        dependencies = List.copyOf(Objects.requireNonNull(dependencies, "dependencies"));
        issues = List.copyOf(Objects.requireNonNull(issues, "issues"));
        Objects.requireNonNull(validatedAt, "validatedAt");
        if (compiledPlan == null) {
            if (compiledPlanDigest != null) {
                throw new IllegalArgumentException("compiledPlanDigest requires compiledPlan");
            }
        } else {
            Objects.requireNonNull(compiledPlanDigest, "compiledPlanDigest");
        }
    }

    public static ReportValidationResult from(ReportCompilationResult compilation, Instant validatedAt) {
        Objects.requireNonNull(compilation, "compilation");
        return new ReportValidationResult(compilation.definitionContentDigest(), compilation.plan(), compilation.compiledPlanDigest(),
                compilation.dependencies(), compilation.issues(), validatedAt);
    }

    public boolean successful() {
        return compiledPlan != null && issues.isEmpty()
                && definitionContentDigest.equals(compiledPlan.definitionContentDigest())
                && compiledPlanDigest.equals(compiledPlan.compiledPlanDigest());
    }
}
