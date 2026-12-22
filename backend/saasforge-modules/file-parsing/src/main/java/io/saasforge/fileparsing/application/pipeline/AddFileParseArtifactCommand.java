package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseArtifactRole;

import java.util.Map;
import java.util.Objects;

public record AddFileParseArtifactCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long inputItemId,
        Long stageReceiptId,
        FileParseArtifactRole artifactRole,
        String fileCode,
        String contentType,
        long sizeBytes,
        String checksumSha256,
        Integer pageIndex,
        String pageLabel,
        Integer width,
        Integer height,
        boolean groupable,
        boolean restricted,
        Map<String, Object> safeSummary,
        String producedByType,
        Long producedById,
        String producedByRef
) {

    public AddFileParseArtifactCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        inputItemId = FileParseWorkspaceCommandSupport.optionalId(inputItemId, "inputItemId");
        stageReceiptId = FileParseWorkspaceCommandSupport.optionalId(stageReceiptId, "stageReceiptId");
        artifactRole = Objects.requireNonNull(artifactRole, "artifactRole must not be null");
        fileCode = FileParseWorkspaceCommandSupport.requireText(fileCode, "fileCode");
        contentType = FileParseWorkspaceCommandSupport.requireText(contentType, "contentType");
        FileParseWorkspaceCommandSupport.requireNonNegative(sizeBytes, "sizeBytes");
        checksumSha256 = FileParseWorkspaceCommandSupport.requireText(checksumSha256, "checksumSha256");
        FileParseWorkspaceCommandSupport.requireNonNegative(pageIndex == null ? 0 : pageIndex, "pageIndex");
        width = FileParseWorkspaceCommandSupport.optionalPositive(width, "width");
        height = FileParseWorkspaceCommandSupport.optionalPositive(height, "height");
        pageLabel = FileParseWorkspaceCommandSupport.optionalText(pageLabel, "pageLabel");
        safeSummary = FileParseWorkspaceCommandSupport.safeMap(safeSummary);
        producedByType = FileParseWorkspaceCommandSupport.requireText(producedByType, "producedByType");
        producedByRef = FileParseWorkspaceCommandSupport.optionalText(producedByRef, "producedByRef");
    }
}
