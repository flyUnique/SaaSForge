package io.saasforge.reporting.application.compilation;

import io.saasforge.reporting.domain.plan.ReportDependency;

import java.util.List;
import java.util.Objects;

/** Identity retained by report_version_dependency after BI binding aliases are omitted. */
public final class ReportDependencySnapshotIdentity {

    private ReportDependencySnapshotIdentity() {
    }

    public static List<ReportDependency> persistedIdentities(List<ReportDependency> dependencies) {
        return Objects.requireNonNull(dependencies, "dependencies").stream()
                .map(ReportDependencySnapshotIdentity::persistedIdentity)
                .distinct()
                .sorted()
                .toList();
    }

    public static ReportDependency persistedIdentity(ReportDependency dependency) {
        return switch (dependency.dependencyType()) {
            case BI_DATASET_VERSION, BI_METRIC_VERSION -> new ReportDependency(
                    dependency.dependencyType(), String.valueOf(dependency.resourceId()),
                    dependency.resourceId(), dependency.version(), dependency.contentDigest());
            case REPORT_FUNCTION, REPORT_RENDERER -> dependency;
        };
    }
}
