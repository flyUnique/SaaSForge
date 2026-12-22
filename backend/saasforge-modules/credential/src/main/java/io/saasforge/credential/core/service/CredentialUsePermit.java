package io.saasforge.credential.core.service;

import io.saasforge.error.ErrorType;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.function.Supplier;

/** A one-use dispatch capability. Revalidation may tighten its cutoff and cannot extend it. */
public final class CredentialUsePermit implements AutoCloseable {
    private final Long id;
    private volatile Instant expiresAt;
    private final Clock clock;
    private Supplier<Instant> validator;
    private boolean consumed;

    CredentialUsePermit(Long id, Instant expiresAt, Clock clock, Runnable validator) {
        this(id, expiresAt, clock, () -> {
            validator.run();
            return expiresAt;
        });
    }

    static CredentialUsePermit capped(Long id, Instant expiresAt, Clock clock, Supplier<Instant> validator) {
        return new CredentialUsePermit(id, expiresAt, clock, validator);
    }

    private CredentialUsePermit(Long id, Instant expiresAt, Clock clock, Supplier<Instant> validator) {
        this.id = Objects.requireNonNull(id);
        this.expiresAt = Objects.requireNonNull(expiresAt);
        this.clock = Objects.requireNonNull(clock);
        this.validator = Objects.requireNonNull(validator);
    }

    public Long id() { return id; }
    public Instant expiresAt() { return expiresAt; }

    public synchronized void consume() {
        if (validator == null) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_CLOSED");
        if (consumed) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_CONSUMED");
        consumed = true;
        requireUnexpired(expiresAt, clock);
        Instant confirmed = Objects.requireNonNull(validator.get());
        if (confirmed.isBefore(expiresAt)) expiresAt = confirmed;
        requireUnexpired(expiresAt, clock);
    }

    static void requireUnexpired(Instant deadline, Clock clock) {
        if (!clock.instant().isBefore(deadline)) {
            throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_PERMIT_EXPIRED");
        }
    }

    @Override public synchronized void close() { validator = null; }
    @Override public String toString() { return "CredentialUsePermit[id=" + id + ", expiresAt=" + expiresAt + "]"; }
}
