package io.saasforge.fileparsing.core.business;

import java.util.List;

public record BusinessMatchResult(
        boolean businessMatched,
        List<FileParseBusinessIssue> issues
) {

    public BusinessMatchResult {
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public static BusinessMatchResult matched() {
        return new BusinessMatchResult(true, List.of());
    }

    public static BusinessMatchResult unmatched(List<FileParseBusinessIssue> issues) {
        return new BusinessMatchResult(false, issues);
    }
}
