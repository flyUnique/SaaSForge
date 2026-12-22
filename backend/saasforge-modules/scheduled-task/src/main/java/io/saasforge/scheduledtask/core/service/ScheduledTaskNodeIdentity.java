package io.saasforge.scheduledtask.core.service;

import java.util.Objects;

public record ScheduledTaskNodeIdentity(String nodeId) {

    public ScheduledTaskNodeIdentity {
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("nodeId must not be blank");
        }
        nodeId = nodeId.trim();
    }

    public static ScheduledTaskNodeIdentity of(String nodeId) {
        return new ScheduledTaskNodeIdentity(Objects.requireNonNull(nodeId, "nodeId must not be null"));
    }
}
