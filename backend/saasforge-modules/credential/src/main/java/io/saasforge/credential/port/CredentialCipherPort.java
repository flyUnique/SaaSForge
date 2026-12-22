package io.saasforge.credential.port;

import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.security.crypto.EncryptedCredential;

public interface CredentialCipherPort {
    String activeKeyVersion();
    EncryptedCredential encrypt(CredentialScope scope, Long ownerId, long version, String materialType,
            CredentialPurpose purpose, byte[] plaintext);

    byte[] decrypt(CredentialScope scope, Long ownerId, long version, String materialType,
            CredentialPurpose purpose, EncryptedCredential encrypted);
}
