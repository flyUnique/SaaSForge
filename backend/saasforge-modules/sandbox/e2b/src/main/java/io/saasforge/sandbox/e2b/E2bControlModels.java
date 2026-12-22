package io.saasforge.sandbox.e2b;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class E2bControlModels {

    private E2bControlModels() {
    }

    public record E2bCreateCommand(
            String templateId,
            Duration ttl,
            Map<String, String> metadata,
            Instant deadline,
            boolean networkAllowed
    ) {
        public E2bCreateCommand(String templateId, Duration ttl, Map<String, String> metadata, Instant deadline) {
            this(templateId, ttl, metadata, deadline, false);
        }
        public E2bCreateCommand {
            templateId = text(templateId, "templateId");
            ttl = positive(ttl, "ttl");
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
            Objects.requireNonNull(deadline, "deadline must not be null");
        }
    }

    public record E2bBoundedSelector(Map<String, String> metadata, int limit) {
        public E2bBoundedSelector {
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
            if (metadata.isEmpty() || limit <= 0 || limit > 100) {
                throw new IllegalArgumentException("metadata must be nonempty and limit must be between 1 and 100");
            }
        }
    }

    public record E2bRestoreCommand(
            String snapshotTemplateId,
            Duration ttl,
            Map<String, String> metadata,
            Instant deadline,
            boolean networkAllowed
    ) {
        public E2bRestoreCommand(String snapshotTemplateId, Duration ttl, Map<String, String> metadata, Instant deadline) {
            this(snapshotTemplateId, ttl, metadata, deadline, false);
        }
        public E2bRestoreCommand {
            snapshotTemplateId = text(snapshotTemplateId, "snapshotTemplateId");
            ttl = positive(ttl, "ttl");
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
            Objects.requireNonNull(deadline, "deadline must not be null");
        }
    }

    public record E2bControlSession(
            String sandboxId,
            String templateId,
            Optional<String> domain,
            Optional<String> envdAccessToken,
            Optional<String> trafficAccessToken,
            State state,
            Optional<Instant> expiresAt,
            Map<String, String> metadata
    ) {
        public E2bControlSession {
            sandboxId = text(sandboxId, "sandboxId");
            templateId = text(templateId, "templateId");
            domain = Objects.requireNonNull(domain, "domain must not be null").map(value -> text(value, "domain"));
            envdAccessToken = Objects.requireNonNull(
                    envdAccessToken, "envdAccessToken must not be null").map(value -> text(value, "envdAccessToken"));
            trafficAccessToken = Objects.requireNonNull(
                    trafficAccessToken, "trafficAccessToken must not be null").map(value -> text(value, "trafficAccessToken"));
            Objects.requireNonNull(state, "state must not be null");
            Objects.requireNonNull(expiresAt, "expiresAt must not be null");
            metadata = Map.copyOf(Objects.requireNonNull(metadata, "metadata must not be null"));
        }

        @Override
        public String toString() {
            return "E2bControlSession[sandboxId=" + sandboxId + ", templateId=" + templateId
                    + ", domain=" + domain + ", envdAccessToken=[REDACTED], trafficAccessToken=[REDACTED]"
                    + ", state=" + state + ", expiresAt=" + expiresAt + ", metadata=" + metadata + "]";
        }
    }

    public record E2bControlMetrics(Map<String, Long> counters, Map<String, String> dimensions) {
        public E2bControlMetrics {
            counters = Map.copyOf(Objects.requireNonNull(counters, "counters must not be null"));
            dimensions = Map.copyOf(Objects.requireNonNull(dimensions, "dimensions must not be null"));
        }
    }

    public record E2bSnapshot(String id, Optional<String> name) {
        public E2bSnapshot {
            id = text(id, "id");
            name = Objects.requireNonNull(name, "name must not be null").map(value -> text(value, "name"));
        }
    }

    public enum State {
        RUNNING,
        PAUSED,
        UNKNOWN
    }

    private static String text(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }

    private static Duration positive(Duration value, String name) {
        Objects.requireNonNull(value, name + " must not be null");
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
        return value;
    }
}
