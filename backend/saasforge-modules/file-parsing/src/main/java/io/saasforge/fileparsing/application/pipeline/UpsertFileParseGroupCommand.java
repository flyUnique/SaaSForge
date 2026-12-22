package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseGroupState;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Objects;

public record UpsertFileParseGroupCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        String groupCode,
        String groupType,
        int groupOrder,
        FileParseGroupState state,
        BigDecimal confidence,
        Map<String, Object> safeSummary,
        String actorType,
        Long actorId,
        String actorRef
) {

    public UpsertFileParseGroupCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        groupCode = FileParseWorkspaceCommandSupport.requireText(groupCode, "groupCode");
        groupType = FileParseWorkspaceCommandSupport.requireText(groupType, "groupType");
        FileParseWorkspaceCommandSupport.requireNonNegative(groupOrder, "groupOrder");
        state = Objects.requireNonNull(state, "state must not be null");
        safeSummary = FileParseWorkspaceCommandSupport.safeMap(safeSummary);
        actorType = FileParseWorkspaceCommandSupport.requireText(actorType, "actorType");
        actorRef = FileParseWorkspaceCommandSupport.optionalText(actorRef, "actorRef");
    }
}
