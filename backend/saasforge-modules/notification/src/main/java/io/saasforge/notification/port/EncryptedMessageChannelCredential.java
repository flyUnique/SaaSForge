package io.saasforge.notification.port;

public record EncryptedMessageChannelCredential(
        String ciphertext,
        String keyVersion
) {

    public EncryptedMessageChannelCredential {
        requireText(ciphertext, "credential ciphertext must not be blank");
        requireText(keyVersion, "credential keyVersion must not be blank");
    }

    private static void requireText(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(message);
        }
    }

    @Override
    public String toString() {
        return "EncryptedMessageChannelCredential[keyVersion=" + keyVersion + ", ciphertext=REDACTED]";
    }
}
