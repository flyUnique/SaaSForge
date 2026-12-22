package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialKind;
import io.saasforge.credential.core.model.CredentialMaterial;

public interface CredentialMaterialCodec {
    byte[] encode(CredentialMaterial material);
    CredentialMaterial decode(CredentialKind kind, byte[] bytes);
}
