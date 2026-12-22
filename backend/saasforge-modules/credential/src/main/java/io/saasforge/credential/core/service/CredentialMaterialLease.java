package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.error.ErrorType;

/** Internal adapter lease; no public endpoint or serialization exposes this capability. */
public final class CredentialMaterialLease implements AutoCloseable {
    private final CredentialRecord credential;
    private final CredentialBinding binding;
    private final CredentialUsePermit permit;
    private CredentialMaterial material;

    CredentialMaterialLease(CredentialRecord credential, CredentialBinding binding, CredentialMaterial material,
            CredentialUsePermit permit) {
        this.credential = credential;
        this.binding = binding;
        this.material = material;
        this.permit = permit;
    }

    public CredentialRecord credential() { return credential; }
    public CredentialBinding binding() { return binding; }
    public CredentialUsePermit permit() { return permit; }
    public synchronized CredentialMaterial material() {
        if (material == null) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_LEASE_CLOSED");
        return material;
    }

    @Override public synchronized void close() {
        permit.close();
        material = null;
    }
    @Override public String toString() { return "CredentialMaterialLease[REDACTED]"; }
}
