package io.saasforge.security.crypto;

public record EncryptedCredential(
        String ciphertext,
        String nonce,
        String keyVersion
) {

    public EncryptedCredential {
        ciphertext = requireText(ciphertext, "ciphertext");
        nonce = requireText(nonce, "nonce");
        keyVersion = requireText(keyVersion, "keyVersion");
    }

    private static String requireText(String value, String fieldName) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(fieldName + " must not be blank");
        }
        return value.trim();
    }
}
