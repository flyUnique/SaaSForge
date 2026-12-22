package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseGroupItem;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;
import io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView;
import io.saasforge.fileparsing.port.FileParseRequestSnapshot;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

public record FileParseStageWorkspace(
        FileParseRequestSnapshot request,
        List<FileParseInputItem> inputItems,
        List<FileParseArtifact> artifacts,
        List<FileParseGroup> groups,
        List<FileParseGroupItem> groupItems,
        List<FileParseCandidateItem> candidateItems,
        List<FileParseIssue> issues,
        Optional<FileParseCheckpoint> openCheckpoint,
        List<FileParseArtifact> sourceEvidenceArtifacts,
        java.util.Map<Long, Long> derivedInputs
) implements FileParseStageWorkspaceView {

    public FileParseStageWorkspace(FileParseRequestSnapshot request, List<FileParseInputItem> inputItems,
            List<FileParseArtifact> artifacts, List<FileParseGroup> groups, List<FileParseGroupItem> groupItems,
            List<FileParseCandidateItem> candidateItems, List<FileParseIssue> issues,
            Optional<FileParseCheckpoint> openCheckpoint, List<FileParseArtifact> sourceEvidenceArtifacts) {
        this(request, inputItems, artifacts, groups, groupItems, candidateItems, issues, openCheckpoint, sourceEvidenceArtifacts, java.util.Map.of());
    }

    @Override public Long inputArtifactId(Long originalArtifactId) { return derivedInputs.getOrDefault(originalArtifactId, originalArtifactId); }

    public FileParseStageWorkspace(FileParseRequestSnapshot request, List<FileParseInputItem> inputItems,
            List<FileParseArtifact> artifacts, List<FileParseGroup> groups, List<FileParseGroupItem> groupItems,
            List<FileParseCandidateItem> candidateItems, List<FileParseIssue> issues,
            Optional<FileParseCheckpoint> openCheckpoint) {
        this(request, inputItems, artifacts, groups, groupItems, candidateItems, issues, openCheckpoint, artifacts);
    }

    public FileParseStageWorkspace {
        derivedInputs = java.util.Map.copyOf(derivedInputs);
        request = Objects.requireNonNull(request, "request must not be null");
        inputItems = FileParseWorkspaceCommandSupport.safeList(inputItems, "inputItems");
        artifacts = FileParseWorkspaceCommandSupport.safeList(artifacts, "artifacts");
        sourceEvidenceArtifacts = FileParseWorkspaceCommandSupport.safeList(sourceEvidenceArtifacts, "sourceEvidenceArtifacts");
        groups = FileParseWorkspaceCommandSupport.safeList(groups, "groups");
        groupItems = FileParseWorkspaceCommandSupport.safeList(groupItems, "groupItems");
        candidateItems = FileParseWorkspaceCommandSupport.safeList(candidateItems, "candidateItems");
        issues = FileParseWorkspaceCommandSupport.safeList(issues, "issues");
        openCheckpoint = openCheckpoint == null ? Optional.empty() : openCheckpoint;
    }
}
