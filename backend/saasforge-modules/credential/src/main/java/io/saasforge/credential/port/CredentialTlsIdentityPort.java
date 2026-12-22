package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialMaterial;
import javax.net.ssl.SSLContext;
import java.time.Instant;

/** Builds a private TLS identity without changing process-wide trust or hostname verification. */
public interface CredentialTlsIdentityPort {
    Identity create(CredentialMaterial.ClientCertificate material);
    interface Identity {
        SSLContext sslContext();
        String fingerprint();
        Instant expiresAt();
    }
}
