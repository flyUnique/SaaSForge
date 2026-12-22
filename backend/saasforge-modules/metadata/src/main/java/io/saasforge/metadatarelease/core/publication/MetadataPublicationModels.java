package io.saasforge.metadatarelease.core.publication;

import java.util.List;
import java.util.Objects;

public final class MetadataPublicationModels {
    private MetadataPublicationModels() { }

    public enum Action { PUBLISH, ACTIVATE, SUBMIT, APPROVE, ENABLE, DISABLE, RETIRE }

    public record Capability(Action action, String label, boolean available, String reason) {
        public Capability {
            Objects.requireNonNull(action, "action");
            if (label == null || label.isBlank() || label.length() > 80) {
                throw new IllegalArgumentException("Publication action label required");
            }
            if (!available && (reason == null || reason.isBlank())) {
                throw new IllegalArgumentException("Unavailable publication action requires a reason");
            }
            if (available && reason != null && reason.isBlank()) reason = null;
        }
    }

    public record State(Long revisionId, String contentRevision, List<Capability> actions) {
        public State {
            if (revisionId == null || revisionId <= 0 || contentRevision == null || contentRevision.isBlank()) {
                throw new IllegalArgumentException("Exact publication revision required");
            }
            actions = List.copyOf(actions);
            if (actions.stream().map(Capability::action).distinct().count() != actions.size()) {
                throw new IllegalArgumentException("Duplicate publication action");
            }
        }
    }
}
