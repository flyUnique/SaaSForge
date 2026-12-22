package io.saasforge.fileparsing.core.toolflow.tool;

import io.saasforge.fileparsing.core.quality.FileParseContentFailureReason;
import io.saasforge.fileparsing.core.stage.FileParseIssueWrite;
import io.saasforge.fileparsing.core.toolflow.FileParseFlowContracts;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;
import java.util.Set;

public record FileParseToolResult(JsonNode value, List<Long> createdArtifactIds, List<FileParseIssueWrite> issues, Failure failure) {
    public FileParseToolResult {
        if (failure != null && value != null && value.isNull()) value = null;
        if ((value == null) == (failure == null)) throw new IllegalArgumentException("tool must return either a value or a typed failure");
        if (value != null) value = FileParseFlowContracts.json(value, 262144);
        createdArtifactIds = List.copyOf(Objects.requireNonNull(createdArtifactIds)); issues = List.copyOf(Objects.requireNonNull(issues));
        createdArtifactIds.forEach(FileParseFlowContracts::positiveId);
        if (createdArtifactIds.size() > 10000 || issues.size() > 10000) throw new IllegalArgumentException("tool evidence budget exceeded");
    }
    @Override public JsonNode value() { return value == null ? null : value.deepCopy(); }
    public static FileParseToolResult success(JsonNode value) { return new FileParseToolResult(value, List.of(), List.of(), null); }
    public enum FailureKind { CONTENT, TEMPORARY, HARD, UNKNOWN }
    public record Failure(FailureKind kind, String code, Set<FileParseContentFailureReason> contentReasons,
            List<Long> evidenceArtifactIds) {
        public Failure {
            Objects.requireNonNull(kind); code = FileParseFlowContracts.text(code, "tool error code");
            if (!code.matches("[A-Z][A-Z0-9_]{0,127}")) throw new IllegalArgumentException("stable safe error code required");
            contentReasons = FileParseFlowContracts.orderedEnums(contentReasons); evidenceArtifactIds = List.copyOf(Objects.requireNonNull(evidenceArtifactIds));
            evidenceArtifactIds.forEach(FileParseFlowContracts::positiveId);
            if (kind == FailureKind.CONTENT && (contentReasons.isEmpty() || evidenceArtifactIds.isEmpty())
                    || kind != FailureKind.CONTENT && !contentReasons.isEmpty()) throw new IllegalArgumentException("content failure requires actual evidence");
        }
    }
}
