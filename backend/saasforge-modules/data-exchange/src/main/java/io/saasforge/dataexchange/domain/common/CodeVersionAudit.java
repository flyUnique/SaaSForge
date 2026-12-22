package io.saasforge.dataexchange.domain.common;

import java.time.Instant;
import java.util.Objects;

/** Immutable CODE registration, publication and first retirement facts, independent of human review. */
public record CodeVersionAudit(Action registration, Action publication, Action retirement) {
    public CodeVersionAudit {
        Objects.requireNonNull(registration, "registration");
        Objects.requireNonNull(publication, "publication");
        if (publication.occurredAt().isBefore(registration.occurredAt())
                || retirement != null && retirement.occurredAt().isBefore(publication.occurredAt())) {
            throw new IllegalArgumentException("CODE action chronology is invalid");
        }
    }

    public static CodeVersionAudit published(CodeVersionExecution execution, Instant occurredAt) {
        var action = new Action(execution, occurredAt);
        return new CodeVersionAudit(action, action, null);
    }

    public CodeVersionAudit retire(CodeVersionExecution execution, Instant occurredAt) {
        if (retirement != null) throw new IllegalStateException("CODE retirement fact is immutable");
        return new CodeVersionAudit(registration, publication, new Action(execution, occurredAt));
    }

    public Action latestAction() {
        return retirement == null ? publication : retirement;
    }

    public record Action(CodeVersionExecution execution, Instant occurredAt) {
        public Action {
            Objects.requireNonNull(execution, "execution");
            Objects.requireNonNull(occurredAt, "occurredAt");
        }
    }
}
