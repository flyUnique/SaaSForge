package io.saasforge.reporting.domain.plan;

import java.util.List;
import java.util.Objects;

public record ReportValidationIssue(String code, String message, String location, List<String> logicalPath) implements Comparable<ReportValidationIssue> {
    public ReportValidationIssue { Objects.requireNonNull(code); Objects.requireNonNull(message); location = location == null ? "" : location; logicalPath = List.copyOf(Objects.requireNonNull(logicalPath)); }
    @Override public int compareTo(ReportValidationIssue other) { return (code + "|" + location + "|" + String.join("/", logicalPath)).compareTo(other.code + "|" + other.location + "|" + String.join("/", other.logicalPath)); }
}
