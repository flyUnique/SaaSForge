package io.saasforge.agent.core.directory;

import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.List;

/** Native directory availability is separate from publication, readiness and the selected version. */
public final class AgentDirectories {
    private AgentDirectories() { }

    public enum Kind {
        DEFINITION("agent:definition", "AGENT_RELEASE"),
        ALIAS("agent:definition", "AGENT_RELEASE"),
        CAPABILITY("agent:capability", "AGENT_CAPABILITY"),
        SKILL("agent:skill", "AGENT_SKILL_RELEASE"),
        MCP("agent:mcp", null);

        private final String resource;
        private final String publication;
        Kind(String resource, String publication) {
            this.resource = resource;
            this.publication = publication;
        }
        public String resource() { return resource; }
        public String publication() { return publication; }
    }

    public enum Status { ACTIVE, DISABLED }

    public enum Action {
        DISABLE("disable", Status.DISABLED),
        ENABLE("enable", Status.ACTIVE);

        private final String permission;
        private final Status result;
        Action(String permission, Status result) {
            this.permission = permission;
            this.result = result;
        }
        public String permission() { return permission; }
        public Status result() { return result; }
    }

    public record Command(MetadataScope metadataScope, long expectedVersionNo, String reason, String idempotencyKey) {
        public Command {
            AgentMetadataOwners.requireScope(metadataScope);
            AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
            reason = requireReason(reason);
            idempotencyKey = requireOperationKey(idempotencyKey);
        }
    }

    public static String requireOperationKey(String key) {
        if (key == null || !key.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
            throw new IllegalArgumentException("invalid agent operation key");
        }
        return key;
    }

    public static String requireReason(String raw) {
        String value = AgentContracts.requireNonBlank(raw, "reason").strip();
        if (value.isBlank() || value.length() > 1000 || raw.indexOf(0) >= 0) {
            throw new IllegalArgumentException("invalid agent operation reason");
        }
        return value;
    }

    public record Target(MetadataOwner owner, Kind kind, Long id) {
        public Target {
            AgentMetadataOwners.require(owner);
            AgentContracts.requirePositiveId(id, "id");
            if (kind == null || (kind == Kind.MCP && owner.tenantId() == null)) {
                throw new IllegalArgumentException("invalid directory target");
            }
        }
    }

    public record DirectoryItem(Long resourceId, Kind resourceType, MetadataScope metadataScope, String code,
                       String name, Status status, long versionNo, Long definitionId, Long releaseId) {
        public Action nextAction() { return status == Status.ACTIVE ? Action.DISABLE : Action.ENABLE; }
    }

    public record DirectoryPage(List<DirectoryItem> items, Long nextId) {
        public DirectoryPage { items = List.copyOf(items); }
    }

    public record DirectoryImpact(Long resourceId, Kind resourceType, MetadataScope metadataScope, String code,
                         String name, Status status, long versionNo, Long definitionId, Long releaseId, Action action,
                         long activeVersions, long activeAliases, long inFlightRuns, boolean hasOtherImpact,
                         boolean allowed, String reasonCode) { }

    public record DirectoryReceipt(Long operationId, String idempotencyKey, Action action, MetadataScope metadataScope,
                          Kind resourceType, Long resourceId, Status status, long versionNo, Instant occurredAt) { }
}
