package io.saasforge.fileparsing.core.stage;

import io.saasforge.fileparsing.core.workspace.FileParseGroupItemRole;

import java.util.List;
import java.util.Objects;

public record FileParseGroupItemsWrite(
        Long tenantId,
        Long sourceAppId,
        Long requestId,
        Long groupId,
        List<Item> items,
        String actorType,
        Long actorId,
        String actorRef
) {

    public FileParseGroupItemsWrite {
        tenantId = requireId(tenantId, "tenantId");
        sourceAppId = requireId(sourceAppId, "sourceAppId");
        requestId = requireId(requestId, "requestId");
        groupId = requireId(groupId, "groupId");
        items = items == null ? List.of() : List.copyOf(items);
        if (items.stream().anyMatch(Objects::isNull)) {
            throw new IllegalArgumentException("items must not contain null");
        }
        actorType = requireText(actorType, "actorType");
        actorRef = optionalText(actorRef, "actorRef");
    }

    public record Item(
            Long artifactId,
            int itemOrder,
            FileParseGroupItemRole roleInGroup
    ) {

        public Item {
            artifactId = requireId(artifactId, "artifactId");
            if (itemOrder < 0) {
                throw new IllegalArgumentException("itemOrder must not be negative");
            }
            roleInGroup = Objects.requireNonNull(roleInGroup, "roleInGroup must not be null");
        }
    }

    private static Long requireId(Long value, String name) {
        if (value == null || value < 1) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static String optionalText(String value, String name) {
        if (value != null && (value.isBlank() || !value.equals(value.trim()))) {
            throw new IllegalArgumentException(name + " must not be blank when present");
        }
        return value;
    }
}
