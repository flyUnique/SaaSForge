package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.credential.core.service.CredentialUsePermit;

@FunctionalInterface
public interface CredentialMaterialConsumer<T> {
    /** Consume the permit immediately before the owning adapter dispatches; never retain or expose the material. */
    T use(CredentialMaterial material, CredentialUsePermit permit);
}
