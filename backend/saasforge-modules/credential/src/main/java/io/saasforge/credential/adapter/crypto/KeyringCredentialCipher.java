package io.saasforge.credential.adapter.crypto;

import io.saasforge.credential.core.model.CredentialPurpose;
import io.saasforge.credential.core.model.CredentialScope;
import io.saasforge.credential.core.model.CredentialValues;
import io.saasforge.credential.core.service.CredentialException;
import io.saasforge.credential.port.CredentialCipherPort;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Objects;

public final class KeyringCredentialCipher implements CredentialCipherPort {
    private final AesGcmCredentialCipher cipher;
    private final String activeVersion;

    public KeyringCredentialCipher(Map<String, byte[]> keys, String activeKeyVersion) {
        this.cipher = new AesGcmCredentialCipher(keys, activeKeyVersion, new SecureRandom());
        this.activeVersion=activeKeyVersion;
    }

    private KeyringCredentialCipher() {
        this.cipher = null;
        this.activeVersion=null;
    }

    public static KeyringCredentialCipher unavailable() {
        return new KeyringCredentialCipher();
    }

    @Override public String activeKeyVersion() { requireKeyring(); return activeVersion; }

    @Override
    public EncryptedCredential encrypt(CredentialScope scope, Long ownerId, long version, String type,
            CredentialPurpose purpose, byte[] plaintext) {
        requireKeyring();
        return cipher.encrypt(aad(scope, ownerId, version, type, purpose), plaintext);
    }

    @Override
    public byte[] decrypt(CredentialScope scope, Long ownerId, long version, String type,
            CredentialPurpose purpose, EncryptedCredential encrypted) {
        requireKeyring();
        byte[] binding = aad(scope, ownerId, version, type, purpose);
        try {
            return cipher.decrypt(binding, encrypted);
        } catch (IllegalArgumentException ex) {
            throw new CredentialException(ErrorType.BUSINESS, "CREDENTIAL_DECRYPTION_FAILED");
        }
    }

    private void requireKeyring() {
        if (cipher == null) {
            throw new CredentialException(ErrorType.BUSINESS, "CREDENTIAL_KEYRING_UNAVAILABLE");
        }
    }

    private static byte[] aad(CredentialScope scope, Long ownerId, long version, String type,
            CredentialPurpose purpose) {
        Objects.requireNonNull(scope, "scope");
        CredentialValues.id(ownerId);
        CredentialValues.positiveVersion(version);
        Objects.requireNonNull(purpose, "purpose");
        if (type == null || !type.matches("[A-Z][A-Z0-9_]{0,47}")) {
            throw new IllegalArgumentException("CREDENTIAL_MATERIAL_TYPE_INVALID");
        }
        String owner = switch (scope.ownerScope()) {
            case TENANT -> "credential:v1|" + scope.appId() + "|" + scope.tenantId();
            case APP -> "credential:v2|APP|" + scope.appId() + "|-";
            case GLOBAL -> "credential:v2|GLOBAL|-|-";
        };
        if (scope.ownerScope() != MetadataScope.TENANT
                && (purpose != CredentialPurpose.LONG_TERM || "OAUTH2_CLIENT".equals(type))) {
            throw new IllegalArgumentException("CREDENTIAL_OAUTH_TENANT_REQUIRED");
        }
        return (owner + "|" + ownerId + "|" + version + "|" + type + "|" + purpose.name())
                .getBytes(StandardCharsets.UTF_8);
    }
}
