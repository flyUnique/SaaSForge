package io.saasforge.metadatarelease.core.model;

import java.util.List;

public record ValidationReport(
        List<ValidationIssue> issues,
        String evidenceDigest
) {
    public ValidationReport {
        issues = ReleaseModelRules.immutableList(issues, "issues");
        evidenceDigest = ReleaseModelRules.digest(evidenceDigest, "evidenceDigest");
    }

    public boolean valid() {
        return issues.isEmpty();
    }
}
