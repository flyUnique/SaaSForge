package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRelationType;

import java.util.Objects;

public record AddFileParseArtifactRelationCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long parentArtifactId,
        Long childArtifactId,
        FileParseArtifactRelationType relationType,
        int relationOrder,
        String createdByType,
        Long createdById,
        String createdByRef
) {

    public AddFileParseArtifactRelationCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        parentArtifactId = FileParseWorkspaceCommandSupport.requireId(parentArtifactId, "parentArtifactId");
        childArtifactId = FileParseWorkspaceCommandSupport.requireId(childArtifactId, "childArtifactId");
        relationType = Objects.requireNonNull(relationType, "relationType must not be null");
        FileParseWorkspaceCommandSupport.requireNonNegative(relationOrder, "relationOrder");
        createdByType = FileParseWorkspaceCommandSupport.requireText(createdByType, "createdByType");
        createdByRef = FileParseWorkspaceCommandSupport.optionalText(createdByRef, "createdByRef");
    }
}
