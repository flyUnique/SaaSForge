package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialBinding;
import io.saasforge.credential.core.model.CredentialRecord;

/** Internal capability-specific live check, executed inside the same admission transaction. */
@FunctionalInterface
public interface CredentialUseConstraint {
    void check(CredentialRecord record, CredentialBinding binding);
}
