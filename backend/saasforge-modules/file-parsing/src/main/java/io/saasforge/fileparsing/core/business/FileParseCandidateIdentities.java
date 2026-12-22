package io.saasforge.fileparsing.core.business;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Restores source identity from trusted request-scoped workspace facts. */
public final class FileParseCandidateIdentities {
    private FileParseCandidateIdentities() { }
    public static FileParseCandidateIdentity from(io.saasforge.fileparsing.core.stage.FileParseStageWorkspaceView workspace,
            Long groupId, Long profileVersionId, Long candidateItemId) {
        Map<Long, Integer> groupPageNumbers = groupId == null
                ? Map.of()
                : workspace.groupItems().stream()
                .filter(item -> groupId.equals(item.groupId()))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(
                        io.saasforge.fileparsing.core.workspace.FileParseGroupItem::artifactId,
                        item -> item.itemOrder() + 1,
                        Math::min
                ));
        java.util.Set<Long> groupArtifactIds = groupId == null
                ? workspace.artifacts().stream().map(io.saasforge.fileparsing.core.workspace.FileParseArtifact::artifactId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet())
                : workspace.groupItems().stream().filter(item -> groupId.equals(item.groupId()))
                .map(io.saasforge.fileparsing.core.workspace.FileParseGroupItem::artifactId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        java.util.Set<Long> groupInputIds = workspace.artifacts().stream()
                .filter(artifact -> groupArtifactIds.contains(artifact.artifactId()))
                .map(io.saasforge.fileparsing.core.workspace.FileParseArtifact::inputItemId)
                .filter(Objects::nonNull)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        List<FileParseCandidateSourceReference> inputs = workspace.inputItems().stream()
                .filter(input -> groupId == null || groupInputIds.contains(input.inputItemId()))
                .map(input -> new FileParseCandidateSourceReference(
                        "INPUT", input.inputItemId(), input.inputItemId(), input.fileCode(), null, null
                ))
                .toList();
        List<FileParseCandidateSourceReference> artifacts = workspace.artifacts().stream()
                .filter(artifact -> groupArtifactIds.contains(artifact.artifactId()))
                .map(artifact -> new FileParseCandidateSourceReference(
                        "ARTIFACT",
                        artifact.artifactId(),
                        artifact.inputItemId(),
                        artifact.fileCode(),
                        artifact.pageIndex() == null ? null : artifact.pageIndex() + 1,
                        groupPageNumbers.get(artifact.artifactId())
                ))
                .toList();
        return new FileParseCandidateIdentity(
                workspace.request().tenantId(),
                workspace.request().sourceAppId(),
                workspace.request().requestId(),
                candidateItemId,
                groupId,
                profileVersionId,
                workspace.request().bizType(),
                workspace.request().bizId(),
                inputs.isEmpty() ? workspace.request().inputFileCode() : inputs.getFirst().fileCode(),
                inputs,
                artifacts
        );
    }

}
