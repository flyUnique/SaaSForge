package io.saasforge.credential.core.service;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialRecord;
import io.saasforge.error.ErrorType;
import java.util.Map;

/** Multiple authorized materials share a single fixed dispatch admission; callers cannot consume only one side. */
public final class CredentialMaterialBundle implements AutoCloseable {
    public record Entry(CredentialRecord credential, CredentialBinding binding, CredentialMaterial material) {
        @Override public String toString() { return "CredentialMaterialBundleEntry[REDACTED]"; }
    }
    private Map<Long,Entry> entries;
    private final CredentialUsePermit permit;
    CredentialMaterialBundle(Map<Long,Entry> entries, CredentialUsePermit permit) { this.entries = Map.copyOf(entries); this.permit = permit; }
    public CredentialUsePermit permit() { return permit; }
    public synchronized Entry entry(Long bindingId) {
        if (entries == null) throw new CredentialException(ErrorType.CONFLICT, "CREDENTIAL_LEASE_CLOSED");
        var value = entries.get(bindingId);
        if (value == null) throw new CredentialException(ErrorType.FORBIDDEN, "CREDENTIAL_BUNDLE_BINDING_MISSING");
        return value;
    }
    @Override public synchronized void close() { permit.close(); entries = null; }
    @Override public String toString() { return "CredentialMaterialBundle[REDACTED]"; }
}
