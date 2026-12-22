package io.saasforge.credential.core.service;

import java.time.Instant;

/** Internal, one-use business dispatch lease. The returned token is never a management response. */
public final class OAuthTokenLease implements AutoCloseable {
    private String token;
    private final Instant expiresAt;
    private final CredentialMaterialLease materialLease;
    private final Runnable invalidator;
    private final io.saasforge.credential.port.CredentialUseConstraint constraint;
    private final String requiredTlsIdentity;
    OAuthTokenLease(String token, Instant expiresAt, CredentialMaterialLease materialLease, Runnable invalidator,
            io.saasforge.credential.port.CredentialUseConstraint constraint, String requiredTlsIdentity) {
        this.token = token;
        this.expiresAt = expiresAt;
        this.materialLease = materialLease;
        this.invalidator = invalidator;
        this.constraint = java.util.Objects.requireNonNull(constraint);
        this.requiredTlsIdentity = requiredTlsIdentity;
    }
    public synchronized String token() {
        if (token == null) throw new IllegalStateException("OAUTH_TOKEN_LEASE_CLOSED");
        return token;
    }
    public synchronized io.saasforge.credential.port.CredentialUseConstraint useConstraint() {
        if (token == null) throw new IllegalStateException("OAUTH_TOKEN_LEASE_CLOSED");
        return constraint;
    }
    public String requiredTlsIdentity() { return requiredTlsIdentity; }
    public Instant expiresAt() { return expiresAt; }
    public CredentialUsePermit permit() { return materialLease.permit(); }
    public void invalidate() { invalidator.run(); }
    @Override public synchronized void close() { token = null; materialLease.close(); }
    @Override public String toString() { return "OAuthTokenLease[REDACTED]"; }
}
