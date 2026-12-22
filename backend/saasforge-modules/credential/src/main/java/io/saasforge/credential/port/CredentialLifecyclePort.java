package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.model.CredentialMaterialFacts;
import io.saasforge.credential.core.model.CredentialRecord;

/** Runs under the owning credential root lock and transaction. Implementations must not perform network I/O. */
public interface CredentialLifecyclePort {
    /** Runs before the owning root is locked; implementations may acquire the complete sorted root plan. */
    default void beforeLock(io.saasforge.credential.core.model.CredentialScope scope, Long credentialId) { }
    void beforeRotate(CredentialRecord current, CredentialMaterial replacement);
    default void beforeRotate(CredentialRecord current, CredentialMaterial replacement, CredentialMaterialFacts facts) {
        beforeRotate(current, replacement);
    }
    void afterChange(CredentialRecord previous, CredentialRecord current, String executionReference);
}
