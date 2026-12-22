package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.crypto.EncryptedCredential;
import java.time.Instant;
import java.util.List;

/** Owned technical envelopes only. Platform inventory returns counts, never envelopes or secret scopes. */
public interface CredentialEnvelopeStore {
    enum Slot { LONG_TERM, ACCESS_TOKEN, REFRESH_TOKEN, PKCE, CODE, RETURNED, REVOCATION }
    record Envelope(CredentialScope scope, Long credentialId, Slot slot, Long rowId, Long ownerId, long materialVersion,
            String materialType, CredentialPurpose purpose, EncryptedCredential encrypted, long wrapVersion) {
        @Override public String toString() { return "CredentialEnvelope[slot="+slot+",REDACTED]"; }
    }
    record KeyAssessment(String keyVersion, long envelopes, boolean retired, Instant snapshotDrainUntil) { }
    List<Envelope> forCredential(CredentialScope scope, Long credentialId, String activeKeyVersion);
    boolean rewrap(Envelope expected, EncryptedCredential next, String source, Instant now);
    int destroyLongTerm(CredentialScope scope, Long credentialId, Instant cutoff, Instant now, String source);
    void acquireKeyReadLease(String keyVersion);
    void acquirePlatformKeyWriteLease(String keyVersion);
    KeyAssessment platformKeyAssessment(String keyVersion);
    void retirePlatformKey(String keyVersion, String source, Instant now);
}
