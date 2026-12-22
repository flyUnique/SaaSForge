package io.saasforge.fileparsing.core.stage;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Safe schema diagnostics supplied by the AI adapter, without model output or instance paths. */
public final class FileParseOutputValidationException extends FileParseStageExecutionException {
    private final List<Map<String, String>> validationIssues;

    public FileParseOutputValidationException(String errorCode, List<Map<String, String>> validationIssues) {
        this(errorCode, validationIssues, false, null);
    }

    public FileParseOutputValidationException(
            String errorCode,
            List<Map<String, String>> validationIssues,
            boolean retryable,
            Instant retryAt
    ) {
        super(errorCode, retryable, retryAt);
        this.validationIssues = validationIssues.stream()
                .map(issue -> Map.of("schemaPath", issue.get("schemaPath"), "keyword", issue.get("keyword")))
                .limit(10).toList();
    }

    public List<Map<String, String>> validationIssues() {
        return validationIssues;
    }
}
