package io.saasforge.sandbox.adapter.crypto;

import io.saasforge.security.crypto.AesGcmCredentialCipher;
import io.saasforge.security.crypto.EncryptedCredential;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Objects;

/** Versioned encrypted storage shared by the sandbox credential protection ports. */
public final class SandboxCredentialCipher {
    private final AesGcmCredentialCipher cipher;

    public SandboxCredentialCipher(AesGcmCredentialCipher cipher) {
        this.cipher = Objects.requireNonNull(cipher, "cipher must not be null");
    }

    public EncryptedCredential encrypt(byte[] credential, String... context) {
        return cipher.encrypt(authenticatedData(context), Objects.requireNonNull(credential, "credential"));
    }

    public byte[] decrypt(EncryptedCredential credential, String... context) {
        return cipher.decrypt(authenticatedData(context), Objects.requireNonNull(credential, "credential"));
    }

    private static byte[] authenticatedData(String[] context) {
        try (var bytes = new ByteArrayOutputStream(); var output = new DataOutputStream(bytes)) {
            for (String field : context) {
                output.writeUTF(Objects.requireNonNull(field, "authenticated context must not be null"));
            }
            output.flush();
            return bytes.toByteArray();
        } catch (IOException ex) {
            throw new IllegalArgumentException("sandbox authenticated context cannot be encoded", ex);
        }
    }
}
