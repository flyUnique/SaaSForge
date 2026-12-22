package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialBinding;

/** Technical cleanup in the root/binding transaction; never revokes a shared authorization connection. */
@FunctionalInterface
public interface CredentialBindingLifecyclePort {
    void unbound(CredentialBinding binding);
}
