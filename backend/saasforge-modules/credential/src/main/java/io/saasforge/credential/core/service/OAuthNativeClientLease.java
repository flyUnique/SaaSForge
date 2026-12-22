package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialMaterial;

import java.time.Clock;
import java.time.Instant;

/** Native protocol capability; no business binding is fabricated for an authorization-code exchange. */
public final class OAuthNativeClientLease implements AutoCloseable {
    private CredentialMaterial.OAuth2Client client;
    private String code;
    private String verifier;
    private final Instant deadline;
    private final Clock clock;
    private Runnable admission;
    private Runnable cleanup;
    private boolean consumed;
    OAuthNativeClientLease(CredentialMaterial.OAuth2Client client, String code, String verifier, Instant deadline,
            Clock clock, Runnable admission, Runnable cleanup) {
        this.client = client; this.code = code; this.verifier = verifier; this.deadline = deadline;
        this.clock = clock; this.admission = admission; this.cleanup = cleanup;
    }
    public synchronized CredentialMaterial.OAuth2Client client() { requireOpen(); return client; }
    public synchronized String code() { requireOpen(); return code; }
    public synchronized String verifier() { requireOpen(); return verifier; }
    public synchronized void admit() {
        requireOpen();
        if (consumed) throw new IllegalStateException("OAUTH_NATIVE_PERMIT_CONSUMED");
        consumed = true;
        CredentialUsePermit.requireUnexpired(deadline, clock);
        admission.run();
        CredentialUsePermit.requireUnexpired(deadline, clock);
    }
    private void requireOpen() { if (admission == null) throw new IllegalStateException("OAUTH_NATIVE_LEASE_CLOSED"); }
    @Override public synchronized void close() {
        if (admission == null) return;
        var close = cleanup;
        admission = null; cleanup = null; client = null; code = null; verifier = null;
        close.run();
    }
    @Override public String toString() { return "OAuthNativeClientLease[REDACTED]"; }
}
