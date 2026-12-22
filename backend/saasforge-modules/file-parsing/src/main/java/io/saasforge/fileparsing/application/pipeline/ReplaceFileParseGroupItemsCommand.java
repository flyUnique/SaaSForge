package io.saasforge.fileparsing.application.pipeline;

import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;

import java.util.List;
import java.util.Objects;

public record ReplaceFileParseGroupItemsCommand(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long groupId,
        List<Item> items,
        String actorType,
        Long actorId,
        String actorRef
) {

    public ReplaceFileParseGroupItemsCommand {
        tenantId = FileParseWorkspaceCommandSupport.requireId(tenantId, "tenantId");
        sourceAppId = FileParseWorkspaceCommandSupport.requireId(sourceAppId, "sourceAppId");
        requestId = FileParseWorkspaceCommandSupport.requireId(requestId, "requestId");
        groupId = FileParseWorkspaceCommandSupport.requireId(groupId, "groupId");
        items = FileParseWorkspaceCommandSupport.safeList(items, "items");
        actorType = FileParseWorkspaceCommandSupport.requireText(actorType, "actorType");
        actorRef = FileParseWorkspaceCommandSupport.optionalText(actorRef, "actorRef");
    }

    public record Item(
            Long artifactId,
            int itemOrder,
            FileParseGroupItemRole roleInGroup
    ) {

        public Item {
            artifactId = FileParseWorkspaceCommandSupport.requireId(artifactId, "artifactId");
            FileParseWorkspaceCommandSupport.requireNonNegative(itemOrder, "itemOrder");
            roleInGroup = Objects.requireNonNull(roleInGroup, "roleInGroup must not be null");
        }
    }
}
