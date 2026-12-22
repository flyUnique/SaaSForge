package io.saasforge.dataexchange.domain.datasource;

import com.fasterxml.jackson.annotation.JsonIgnore;

import java.util.Objects;

public record EncryptedCredentialEnvelope(
        @JsonIgnore String ciphertext,
        @JsonIgnore String iv,
        String keyVersion
) {

    public EncryptedCredentialEnvelope {
        requireText(ciphertext, "ciphertext");
        requireText(iv, "iv");
        requireText(keyVersion, "keyVersion");
    }

    @Override
    public String toString() {
        return "EncryptedCredentialEnvelope["
                + "ciphertext=<redacted>, iv=<redacted>, keyVersion=" + keyVersion + "]";
    }

    private static void requireText(String value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isBlank() || !value.equals(value.trim())) {
            throw new IllegalArgumentException(name + " must be non-blank and trimmed");
        }
    }
}
