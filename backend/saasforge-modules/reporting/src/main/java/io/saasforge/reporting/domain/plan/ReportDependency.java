package io.saasforge.reporting.domain.plan;

import java.util.Objects;

public record ReportDependency(ReportDependencyType dependencyType, String resourceKey, Long resourceId,
                               String version, String contentDigest) implements Comparable<ReportDependency> {
    public ReportDependency { Objects.requireNonNull(dependencyType); Objects.requireNonNull(resourceKey); Objects.requireNonNull(version); Objects.requireNonNull(contentDigest); }
    @Override public int compareTo(ReportDependency other) { return (dependencyType + ":" + resourceKey + ":" + version).compareTo(other.dependencyType + ":" + other.resourceKey + ":" + other.version); }
}
