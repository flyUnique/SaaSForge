package io.saasforge.fileparsing.core.business;

import java.util.List;

public record BusinessValidationResult(
        boolean validationPassed,
        List<FileParseBusinessIssue> issues
) {

    public BusinessValidationResult {
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    public static BusinessValidationResult valid() {
        return new BusinessValidationResult(true, List.of());
    }

    public static BusinessValidationResult invalid(List<FileParseBusinessIssue> issues) {
        return new BusinessValidationResult(false, issues);
    }
}
