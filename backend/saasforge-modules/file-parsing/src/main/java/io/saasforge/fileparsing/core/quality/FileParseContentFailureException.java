package io.saasforge.fileparsing.core.quality;

import io.saasforge.fileparsing.core.stage.FileParseStageExecutionException;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** A registered concrete extractor's claim; the durable wrapper must still verify capability, policy and evidence. */
public final class FileParseContentFailureException extends FileParseStageExecutionException implements io.saasforge.fileparsing.core.flow.FileParsePendingDiagnosticFailure {
    private final List<FileParseContentProblem> problems;
    private final List<Long> sourceArtifactIds;
    private final List<Long> evidenceArtifactIds;
    private final List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics;

    public FileParseContentFailureException(String code, List<FileParseContentProblem> problems,
            List<Long> sourceArtifactIds, List<Long> evidenceArtifactIds) {
        this(code, problems, sourceArtifactIds, evidenceArtifactIds, List.of());
    }
    public FileParseContentFailureException(String code, List<FileParseContentProblem> problems,
            List<Long> sourceArtifactIds, List<Long> evidenceArtifactIds,
            List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics) {
        super(code, false);
        if (diagnostics == null || diagnostics.size() > 20_000) throw new IllegalArgumentException("diagnostic budget exceeded");
        this.diagnostics = List.copyOf(diagnostics);
        if (code == null || !code.matches("[A-Z][A-Z0-9_]{1,159}")
                || problems == null || problems.isEmpty() || problems.size() > 128) {
            throw new IllegalArgumentException("content failure requires bounded safe issues");
        }
        this.problems = List.copyOf(problems);
        this.sourceArtifactIds = ids(sourceArtifactIds);
        this.evidenceArtifactIds = ids(evidenceArtifactIds);
    }

    public List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> diagnostics() { return diagnostics; }
    public FileParseContentFailureException withDiagnostics(List<io.saasforge.fileparsing.core.layout.FileParsePendingLayoutDiagnostic> values) {
        return new FileParseContentFailureException(getMessage(), problems, sourceArtifactIds, evidenceArtifactIds, values);
    }
    public FileParseContentFailureException withPublishedDiagnostics(List<Long> values) {
        var ids = new java.util.ArrayList<>(evidenceArtifactIds); ids.addAll(values);
        return new FileParseContentFailureException(getMessage(), problems, sourceArtifactIds, ids.stream().distinct().toList());
    }
    public List<FileParseContentProblem> problems() { return problems; }
    public Set<FileParseContentFailureReason> reasons() {
        return problems.stream().map(FileParseContentProblem::reason).collect(Collectors.toUnmodifiableSet());
    }
    public List<Long> sourceArtifactIds() { return sourceArtifactIds; }
    public List<Long> evidenceArtifactIds() { return evidenceArtifactIds; }

    private static List<Long> ids(List<Long> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > 20_000 || ids.stream().anyMatch(id -> id == null || id < 1)
                || ids.stream().distinct().count() != ids.size()) throw new IllegalArgumentException("content failure requires distinct source evidence");
        return List.copyOf(ids);
    }
}
