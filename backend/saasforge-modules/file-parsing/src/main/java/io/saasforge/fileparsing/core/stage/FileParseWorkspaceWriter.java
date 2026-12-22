package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseCandidateItem;
import io.saasforge.fileparsing.core.workspace.FileParseCheckpoint;
import io.saasforge.fileparsing.core.workspace.FileParseArtifact;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelation;
import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;
import io.saasforge.fileparsing.core.workspace.FileParseGroup;
import io.saasforge.fileparsing.core.workspace.FileParseInputItem;
import io.saasforge.fileparsing.core.workspace.FileParseIssue;

/**
 * Request-scoped mutation port for stage processors. Implementations belong to
 * the application/adapter layers and must persist only the supplied scope.
 */
public interface FileParseWorkspaceWriter {

    FileParseInputItem addInputItem(FileParseInputItemWrite command);

    FileParseArtifact addArtifact(FileParseArtifactWrite command);

    default FileParseArtifact addFormalAiOutput(FileParseArtifactWrite command, FormalFileParseAiOutput proof) {
        throw new IllegalStateException("Formal AI output publication is unavailable");
    }

    default FileParseArtifact requireFormalAiOutput(String fileCode, FormalFileParseAiOutput proof) {
        throw new IllegalStateException("Formal AI output publication is unavailable");
    }

    FileParseArtifactRelation addArtifactRelation(FileParseArtifactRelationWrite command);

    /** Publish the artifact and its source relation together within the owning workspace transaction. */
    default FileParseArtifact addRelatedArtifact(FileParseArtifactWrite command, Long parentArtifactId,
            FileParseArtifactRelationType relationType, int order) {
        var artifact = addArtifact(command);
        addArtifactRelation(new FileParseArtifactRelationWrite(command.tenantId(), command.sourceAppId(), command.requestId(),
                parentArtifactId, artifact.artifactId(), relationType, order,
                command.producedByType(), command.producedById(), command.producedByRef()));
        return artifact;
    }

    FileParseCandidateItem addCandidateItem(FileParseCandidateItemWrite command);

    FileParseIssue addIssue(FileParseIssueWrite command);

    FileParseGroup upsertGroup(FileParseGroupWrite command);

    void replaceGroupItems(FileParseGroupItemsWrite command);

    FileParseCheckpoint openCheckpoint(FileParseCheckpointWrite command);
}
