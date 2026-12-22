package io.saasforge.credential.port.oauth;

import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Explicit PLATFORM maintenance contract; ordinary OAuth queries remain scoped. No secret envelopes are returned. */
public interface OAuthPlatformRecoveryScanPort {
    record Cursor(Instant updatedAt, Long operationId) {
        public Cursor { Objects.requireNonNull(updatedAt); CredentialValues.id(operationId); }
    }
    record Candidate(CredentialScope scope, Long credentialId, Long operationId, Instant updatedAt) {
        public Candidate { Objects.requireNonNull(scope); CredentialValues.id(credentialId); CredentialValues.id(operationId); Objects.requireNonNull(updatedAt); }
        public Cursor cursor() { return new Cursor(updatedAt, operationId); }
    }
    List<Candidate> scanPlatformRecoverable(Instant now, Cursor after, int limit);
}
