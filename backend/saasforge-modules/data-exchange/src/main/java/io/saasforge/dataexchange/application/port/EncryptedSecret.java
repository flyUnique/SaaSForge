package io.saasforge.dataexchange.application.port;

public final class EncryptedSecret {

    private final String ciphertext;
    private final String iv;
    private final String keyVersion;

    public EncryptedSecret(String ciphertext, String iv, String keyVersion) {
        this.ciphertext = requireText(ciphertext, "ciphertext");
        this.iv = requireText(iv, "iv");
        this.keyVersion = requireText(keyVersion, "keyVersion");
    }

    public String ciphertext() {
        return ciphertext;
    }

    public String iv() {
        return iv;
    }

    public String keyVersion() {
        return keyVersion;
    }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof EncryptedSecret secret
                && ciphertext.equals(secret.ciphertext) && iv.equals(secret.iv) && keyVersion.equals(secret.keyVersion);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(ciphertext, iv, keyVersion);
    }

    @Override
    public String toString() {
        return "EncryptedSecret[keyVersion=" + keyVersion + ", ciphertext=REDACTED, iv=REDACTED]";
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
