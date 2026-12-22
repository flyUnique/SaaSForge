package io.saasforge.credential.core.oauth.model;

import io.saasforge.credential.core.model.CredentialValues;
import java.time.Instant;
import java.util.Objects;

/** Immutable physical Worker ownership and actual protocol execution budget. */
public record OAuthOperationExecution(Long jobId, int attempt, Instant startedAt, Instant deadline) {
    public OAuthOperationExecution {
        CredentialValues.id(jobId);
        if (attempt < 1) throw new IllegalArgumentException("OAUTH_EXECUTION_ATTEMPT_INVALID");
        Objects.requireNonNull(startedAt);
        Objects.requireNonNull(deadline);
        if (!startedAt.isBefore(deadline)) throw new IllegalArgumentException("OAUTH_EXECUTION_DEADLINE_INVALID");
    }
}
