package io.saasforge.agent.core.directory;

import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.directory.AgentDirectories.Kind;
import io.saasforge.agent.core.directory.AgentDirectories.Target;
import io.saasforge.agent.core.scope.AgentMetadataOwners;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.metadata.MetadataScope;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Native version retirement, abandonment and removal of unused directory entries. */
public final class AgentLifecycle {
    private AgentLifecycle() { }

    public enum State { ACTIVE, DISABLED, STAGED, ABANDONED, RETIRED, DELETED, UNBOUND }

    public enum Action {
        RETIRE("publish", State.ACTIVE, State.RETIRED),
        SECURITY_RETIRE("security-retire", State.ACTIVE, State.RETIRED),
        ABANDON("manage", State.STAGED, State.ABANDONED),
        DELETE("delete", null, State.DELETED),
        UNBIND("unbind", State.DISABLED, State.UNBOUND);

        private final String permission;
        private final State required;
        private final State result;

        Action(String permission, State required, State result) {
            this.permission = permission;
            this.required = required;
            this.result = result;
        }

        public String permission() { return permission; }
        public State result() { return result; }

        public boolean accepts(State state) {
            return required == null ? state == State.ACTIVE || state == State.DISABLED : state == required;
        }

        public boolean blockedBy(boolean references) {
            return references && this != SECURITY_RETIRE;
        }
    }

    public record Subject(Target target, Long versionId, Action action) {
        public Subject {
            Objects.requireNonNull(target);
            if (versionId != null) AgentContracts.requirePositiveId(versionId, "versionId");
            var kind = target.kind();
            boolean versions = kind == Kind.CAPABILITY || kind == Kind.DEFINITION;
            boolean valid = switch (action) {
                case RETIRE, SECURITY_RETIRE, ABANDON -> versions && versionId != null;
                case DELETE -> (versions || kind == Kind.MCP) && versionId == null;
                case UNBIND -> kind == Kind.ALIAS && versionId == null;
            };
            if (!valid) throw new IllegalArgumentException("Invalid lifecycle action for target");
        }
    }

    public record Command(MetadataScope metadataScope, Long versionId, long expectedVersionNo, String reason,
                          String idempotencyKey) {
        public Command {
            AgentMetadataOwners.requireScope(metadataScope);
            if (versionId != null) AgentContracts.requirePositiveId(versionId, "versionId");
            AgentContracts.requireNonNegative(expectedVersionNo, "expectedVersionNo");
            reason = AgentDirectories.requireReason(reason);
            idempotencyKey = AgentDirectories.requireOperationKey(idempotencyKey);
        }
    }

    public record LifecycleVersion(Long versionId, int version, State status, long versionNo,
                          AgentCapabilityExecutionTarget executionTarget, String contentHash) { }

    public record LifecycleVersions(List<LifecycleVersion> items, Long nextId) {
        public LifecycleVersions { items = List.copyOf(items); }
    }

    public record LifecycleDependency(String type, Long id, String status, boolean direct, boolean blocking, boolean inFlight) { }

    public record LifecycleImpact(MetadataScope metadataScope, Kind resourceType, Long resourceId, String code, Action action,
                         Long versionId, Integer version, long versionNo, State status, boolean allowed, String reasonCode,
                         long blockingTotal, long inFlightTotal, boolean hasOtherImpact, List<LifecycleDependency> items,
                         long total, int pageNo, int pageSize, long totalPages, boolean hasNext) {
        public LifecycleImpact { items = List.copyOf(items); }
    }

    public record LifecycleReceipt(Long operationId, String idempotencyKey, Action action, MetadataScope metadataScope,
                          Kind resourceType, Long resourceId, Long versionId, State status, long versionNo,
                          Instant occurredAt) { }
}
